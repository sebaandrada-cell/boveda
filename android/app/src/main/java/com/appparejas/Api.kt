package com.appparejas

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Api.kt — Cliente HTTP (sin dependencias externas) que refleja el backend.
 * Persiste los tokens en TokenStore (EncryptedSharedPreferences) y renueva el access
 * token automáticamente cuando una llamada devuelve 401.
 */
/** Traduce una excepción de red a un mensaje claro (para mostrar el error REAL al usuario). */
fun diagnoseNetwork(e: Throwable): String = when (e) {
    is java.net.UnknownHostException -> "Server not found (DNS). Check the backend domain."
    is javax.net.ssl.SSLHandshakeException -> "Untrusted TLS certificate: Android rejected the server certificate (self-signed or incomplete chain?)."
    is javax.net.ssl.SSLException -> "TLS/SSL error: ${e.message ?: ""}"
    is java.net.ConnectException -> "Could not connect (port closed or server down)."
    is java.net.SocketTimeoutException -> "Connection timed out."
    else -> "${e.javaClass.simpleName}: ${e.message ?: "network error"}"
}

class Api(
    // URL por configuración de build (BuildConfig.BASE_URL): debug → emulador (10.0.2.2:3000),
    // release → dominio HTTPS de producción. Se define en build.gradle.kts.
    private val baseUrl: String = BuildConfig.BASE_URL,
    private val store: TokenStore? = null
) {
    data class Item(
        val id: String, val status: String, val uploader: String,
        val mime: String, val confirmedByMe: Boolean, val confirmations: Int,
        val deleteAt: Double? = null, val deletedBy: String? = null,
        val keyVersion: Int = 0,                                  // versión de la DEK con que se cifró
        val createdAt: Long? = null,                              // cuándo llegó (ms); null con un servidor anterior
        val hasThumb: Boolean = false
    )
    data class Vault(val id: String, val name: String?, val status: String, val destroyAt: Double?, val destroyedBy: String?,
                     val hasMyKey: Boolean, val memberCount: Int, val maxMembers: Int,
                     val keyVersion: Int = 0, val rekeyNeeded: Boolean = false)
    data class Member(val userId: String, val name: String?)
    data class VaultResponse(val me: String?, val vault: Vault?, val members: List<String>, val items: List<Item>, val alerts: List<String>,
                             val memberNames: List<Member> = emptyList(), val myName: String? = null,
                             val events: List<Event> = emptyList())
    /** Alguien entró o salió del grupo: kind = "joined", "removed" (lo sacó [by]) o "left" (se fue). */
    data class Event(val kind: String, val by: String, val userId: String, val name: String?, val at: Double)
    /** Mi DEK sellada (null si aún no me la dieron) y la versión vigente de la clave del grupo. */
    data class MyKey(val wrappedDek: String?, val keyVersion: Int, val rekeyNeeded: Boolean)
    data class MemberKey(val userId: String, val publicKey: String?, val hasKey: Boolean)
    /** [latestAt]: cuándo hizo algo otra persona por última vez (0 = nunca, o un servidor anterior). */
    data class VaultSummary(val id: String, val name: String?, val status: String, val memberCount: Int, val maxMembers: Int, val latestAt: Long = 0L)

    // Agrega ?vaultId= a una ruta de grupo.
    private fun vp(path: String, vid: String?): String =
        if (vid == null) path else path + (if (path.contains("?")) "&" else "?") + "vaultId=" + vid

    class HttpError(val code: Int, msg: String) : RuntimeException(msg)

    val isLoggedIn: Boolean get() = store?.access != null

    private fun open(path: String, method: String): HttpURLConnection {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10000; c.readTimeout = 15000
        store?.access?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        return c
    }

    private fun readBody(c: HttpURLConnection): ByteArray {
        val s = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        return s?.readBytes() ?: ByteArray(0)
    }

    // --- Núcleo HTTP con auto-refresh en 401 ---
    // De una en una: cada renovación gasta el refresh token, y dos a la vez con el mismo cerrarían la sesión.
    private val refreshLock = Mutex()
    private suspend fun <T> withRefresh(call: suspend () -> T): T = withContext(Dispatchers.IO) {
        val used = store?.access
        try { call() }
        catch (e: HttpError) {
            if (e.code != 401) throw e
            val renewed = refreshLock.withLock {
                val current = store?.access
                (current != null && current != used) || refreshAccess()   // quizá ya la renovó otra llamada
            }
            if (renewed) call()   // reintenta una vez tras renovar
            else throw e
        }
    }

    // IMPORTANTE: toda la E/S de red corre en Dispatchers.IO. Si no, al llamarse desde un
    // CoroutineScope de UI (Main) Android lanza NetworkOnMainThreadException y falla TODO el login.
    private suspend fun rawPostJson(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val c = open(path, "POST")
        c.setRequestProperty("Content-Type", "application/json")
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = String(readBody(c))
        if (c.responseCode !in 200..299) throw HttpError(c.responseCode, text)
        if (text.isEmpty()) JSONObject() else JSONObject(text)
    }

    private suspend fun rawPostBytes(path: String, data: ByteArray, mime: String, keyVersion: Int): Pair<Int, String> = withContext(Dispatchers.IO) {
        val c = open(path, "POST")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("X-Mime", mime)
        c.setRequestProperty("X-Key-Version", keyVersion.toString())
        c.doOutput = true
        c.outputStream.use { it.write(data) }
        if (c.responseCode == 401) throw HttpError(401, "unauthorized")
        c.responseCode to String(readBody(c))
    }

    private suspend fun rawGetBytes(path: String): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        val c = open(path, "GET")
        val code = c.responseCode
        if (code == 401) throw HttpError(401, "unauthorized")
        Pair(code, readBody(c))
    }

    /** GET que exige un 2xx: un error del servidor no debe leerse como «no hay nada». */
    private suspend fun getJson(path: String): JSONObject {
        val (code, bytes) = rawGetBytes(path)
        if (code !in 200..299) throw HttpError(code, String(bytes))
        return JSONObject(String(bytes))
    }

    // Renueva el access token usando el refresh guardado. Devuelve true si lo logró.
    private fun refreshAccess(): Boolean {
        val rt = store?.refresh ?: return false
        return try {
            val c = (URL(baseUrl + "/auth/refresh").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); doOutput = true
                connectTimeout = 10000; readTimeout = 15000
            }
            c.outputStream.use { it.write(JSONObject().put("refreshToken", rt).toString().toByteArray()) }
            if (c.responseCode !in 200..299) { if (Session.rejected(c.responseCode)) store.clear(); return false }
            val o = JSONObject(String(c.inputStream.readBytes()))
            store.access = o.getString("token")
            store.refresh = o.getString("refreshToken")
            true
        } catch (e: Exception) { false }
    }

    // ---- Endpoints de alto nivel ----
    var myUserId: String? = null
        private set

    /** Registra. El código de verificación llega solo por correo, nunca en la respuesta. */
    suspend fun register(email: String, password: String, birthDate: String, publicKey: String,
                         name: String = "") {
        // El backend exige verificar el email: responde { needsVerification, email }
        // SIN tokens. Los tokens se emiten luego en verify(). No parsear token/userId acá.
        rawPostJson("/auth/register", JSONObject()
            .put("email", email).put("password", password).put("birthDate", birthDate)
            .put("publicKey", publicKey)
            .put("name", name))
    }

    suspend fun setName(name: String) { withRefresh { rawPostJson("/me/name", JSONObject().put("name", name)) } }

    /** Borra la cuenta del usuario autenticado en el servidor. */
    suspend fun deleteAccount() { withRefresh { rawPostJson("/auth/delete-account", JSONObject()) } }

    /** Verifica el email con el código recibido. Si es correcto, emite y guarda los tokens. */
    suspend fun verify(email: String, code: String): Boolean {
        return try {
            val r = rawPostJson("/auth/verify", JSONObject().put("email", email).put("code", code))
            myUserId = r.getString("userId")
            store?.access = r.getString("token")
            store?.refresh = r.getString("refreshToken")
            true
        } catch (e: Exception) { false }
    }

    /** Reenvía el código de verificación por correo. */
    suspend fun resend(email: String) {
        runCatching { rawPostJson("/auth/resend", JSONObject().put("email", email)) }
    }

    /** Prueba de conectividad contra el backend (/health). null = OK; si no, el motivo. */
    suspend fun healthCheck(): String? = healthCheckUrl(baseUrl + "/health")

    /** Prueba una URL HTTPS cualquiera. null = conectó; si no, diagnóstico del error. */
    suspend fun healthCheckUrl(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.requestMethod = "GET"
            val code = c.responseCode
            if (code in 200..399) null else "HTTP $code"
        } catch (e: Exception) { diagnoseNetwork(e) }
    }

    // Guarda el motivo real del último fallo de SSO (para mostrarlo en la UI en vez de un genérico).
    var lastSsoError: String? = null
        private set

    /** SSO con Google/Apple. Devuelve "ok" | "birthdate" (falta DOB) | "error". */
    suspend fun sso(provider: String, idToken: String, publicKey: String, birthDate: String?): String {
        return try {
            lastSsoError = null
            val j = JSONObject().put("provider", provider).put("idToken", idToken).put("publicKey", publicKey)
            if (birthDate != null) j.put("birthDate", birthDate)
            val r = rawPostJson("/auth/sso", j)
            myUserId = r.getString("userId"); store?.access = r.getString("token"); store?.refresh = r.getString("refreshToken")
            "ok"
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg.contains("birth_date_required")) "birthdate"
            else { lastSsoError = if (e is HttpError) msg else diagnoseNetwork(e); "error" }
        }
    }

    // errorBody contiene el cuerpo JSON del error del server (p.ej. {"error":"email_not_verified"}).
    // El login ya no trae la clave privada envuelta con la contraseña: en un dispositivo nuevo se pide la frase.
    data class LoginResult(val ok: Boolean, val publicKey: String?, val errorBody: String? = null)
    suspend fun login(email: String, password: String): LoginResult {
        return try {
            val r = rawPostJson("/auth/login", JSONObject().put("email", email).put("password", password))
            myUserId = r.getString("userId"); store?.access = r.getString("token"); store?.refresh = r.getString("refreshToken")
            LoginResult(true, if (r.isNull("publicKey")) null else r.getString("publicKey"))
        } catch (e: Exception) {
            // HttpError → cuerpo JSON del server; otra excepción → diagnóstico de red real.
            val body = if (e is HttpError) e.message else diagnoseNetwork(e)
            LoginResult(false, null, body)
        }
    }

    /** Borrado selectivo: borra UNA foto (unilateral). */
    suspend fun deleteItem(vid: String?, id: String, graceSeconds: Int): Int = withRefresh {
        val c = open(vp(Endpoints.deleteItem(id, graceSeconds), vid), "DELETE")
        val code = c.responseCode
        if (code !in 200..299) throw HttpError(code, String(readBody(c)))
        code
    }

    data class Recovery(val wrappedPrivateKey: String?, val publicKey: String?)
    suspend fun getRecovery(): Recovery = withRefresh {
        val o = getJson("/auth/recovery")
        Recovery(
            if (o.isNull("wrappedPrivateKey")) null else o.getString("wrappedPrivateKey"),
            if (o.isNull("publicKey")) null else o.getString("publicKey"))
    }
    suspend fun postRecovery(wrappedPrivateKey: String) {
        withRefresh { rawPostJson("/auth/recovery", JSONObject().put("wrappedPrivateKey", wrappedPrivateKey)) }
    }

    suspend fun postVaultKey(vid: String?, forUserId: String, wrappedDek: String, keyVersion: Int) {
        withRefresh { rawPostJson(vp("/vault/keys", vid), JSONObject().put("forUserId", forUserId)
            .put("wrappedDek", wrappedDek).put("keyVersion", keyVersion)) }
    }
    suspend fun getMyKey(vid: String?): MyKey? = withRefresh {
        val (code, bytes) = rawGetBytes(vp("/vault/key", vid))
        if (code !in 200..299) return@withRefresh null
        val o = JSONObject(String(bytes))
        MyKey(if (o.isNull("wrappedDek")) null else o.getString("wrappedDek"),
            o.optInt("keyVersion", 0), o.optBoolean("rekeyNeeded", false))
    }
    /** Cadena de claves: versión → DEK(versión-1) cifrada con DEK(versión). */
    suspend fun getKeyChain(vid: String?): Map<Int, String> = withRefresh {
        val (code, bytes) = rawGetBytes(vp("/vault/key/chain", vid))
        if (code !in 200..299) return@withRefresh emptyMap()
        val a = JSONObject(String(bytes)).optJSONArray("chain") ?: return@withRefresh emptyMap()
        (0 until a.length()).associate { i -> a.getJSONObject(i).let { it.getInt("version") to it.getString("wrappedPrev") } }
    }
    /** Rota la DEK tras una salida. Devuelve el HTTP (200 bien; 409 la versión o los integrantes cambiaron). */
    suspend fun rotateKey(vid: String?, fromVersion: Int, keys: List<Pair<String, String>>, prevWrapped: String): Int = try {
        val arr = org.json.JSONArray()
        keys.forEach { (uid, w) -> arr.put(JSONObject().put("userId", uid).put("wrappedDek", w)) }
        withRefresh { rawPostJson(vp("/vault/rotate", vid), JSONObject().put("fromVersion", fromVersion)
            .put("keys", arr).put("prevWrapped", prevWrapped)) }
        200
    } catch (e: HttpError) { e.code }
    /** Saca a otro integrante del grupo. */
    suspend fun removeMember(vid: String, userId: String) {
        withRefresh { rawPostJson("/vaults/$vid/members/$userId/remove", JSONObject()) }
    }
    /** Deja constancia de que se aceptó esta versión de los términos. false = el servidor aún no tiene la ruta. */
    suspend fun acceptTerms(version: String): Boolean = try {
        withRefresh { rawPostJson("/me/terms", JSONObject().put("version", version)) }
        true
    } catch (e: HttpError) { if (e.code == 404) false else throw e }

    /** Denuncia una foto (itemId) o a un integrante (userId). Nunca se manda la foto. */
    suspend fun report(vid: String, itemId: String?, userId: String, reason: ReportReason, details: String) {
        val j = JSONObject().put("userId", userId).put("reason", reason.key).put("details", details)
        if (itemId != null) j.put("itemId", itemId)
        withRefresh { rawPostJson("/vaults/$vid/report", j) }
    }

    /** Bloquea a un integrante: sale de los grupos que compartimos y no volvemos a coincidir. */
    suspend fun blockMember(vid: String, userId: String) {
        withRefresh { rawPostJson("/vaults/$vid/members/$userId/block", JSONObject()) }
    }
    suspend fun listBlocks(): List<Member> = withRefresh {
        val a = getJson("/me/blocks").optJSONArray("blocks") ?: return@withRefresh emptyList()
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Member(it.getString("userId"), if (it.isNull("name")) null else it.getString("name")) } }
    }
    suspend fun unblock(userId: String) {
        withRefresh {
            val c = open("/me/blocks/$userId", "DELETE")
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code, String(readBody(c)))
        }
    }

    /** Salir del grupo. Con deletePhotos se borran para todos las fotos que subí. */
    suspend fun leaveVault(vid: String, deletePhotos: Boolean) {
        withRefresh { rawPostJson("/vaults/$vid/leave", JSONObject().put("deletePhotos", deletePhotos)) }
    }
    /** Anula el código de invitación del grupo (el siguiente que se pida será otro). */
    suspend fun revokeInvite(vid: String) {
        withRefresh {
            val c = open("/vaults/$vid/invite?rotate=1", "DELETE")
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code, String(readBody(c)))
        }
    }
    suspend fun getMembers(vid: String?): List<MemberKey> = withRefresh {
        val a = getJson(vp("/vault/members", vid)).optJSONArray("members") ?: return@withRefresh emptyList()
        (0 until a.length()).map { i ->
            val it = a.getJSONObject(i)
            MemberKey(it.getString("userId"),
                if (it.isNull("publicKey")) null else it.getString("publicKey"),
                it.getBoolean("hasKey"))
        }
    }

    // ---- Grupos ----
    suspend fun listVaults(): List<VaultSummary> = withRefresh {
        val a = getJson("/vaults").optJSONArray("vaults") ?: return@withRefresh emptyList()
        (0 until a.length()).map { i ->
            val it = a.getJSONObject(i)
            VaultSummary(it.getString("id"), if (it.isNull("name")) null else it.getString("name"),
                it.getString("status"), it.getInt("memberCount"), it.getInt("maxMembers"), it.optLong("latestAt"))
        }
    }
    /** Crea un grupo y devuelve (vaultId, inviteCode). */
    suspend fun createVault(name: String): Pair<String, String> = withRefresh {
        val r = rawPostJson("/vaults", JSONObject().put("name", name))
        Pair(r.getString("vaultId"), r.getString("inviteCode"))
    }
    /** Igual que getVaultInvite pero devuelve también el HTTP para poder explicar el fallo (-1 = red). */
    /** [expiresAt] (ms) es null con los servidores que aún no lo mandan. */
    data class InviteResult(val code: String?, val http: Int, val expiresAt: Long? = null)
    suspend fun getVaultInviteResult(vid: String): InviteResult = try {
        withRefresh {
            val (code, bytes) = rawGetBytes("/vaults/$vid/invite")
            if (code !in 200..299) return@withRefresh InviteResult(null, code)
            val o = JSONObject(String(bytes))
            InviteResult(o.optString("inviteCode", null), code, o.optLong("expiresAt").takeIf { it > 0 })
        }
    } catch (e: HttpError) { InviteResult(null, e.code) } catch (e: Exception) { InviteResult(null, -1) }

    /** Código de invitación de un grupo (para sumar gente). */
    suspend fun getVaultInvite(vid: String): String? = withRefresh {
        val (code, bytes) = rawGetBytes("/vaults/$vid/invite")
        if (code !in 200..299) null else JSONObject(String(bytes)).optString("inviteCode", null)
    }
    /** Un miembro sube la clave del grupo envuelta con el secreto del código (el secreto no se envía). */
    suspend fun postInviteKey(vid: String, code: String, wrappedKey: String, keyVersion: Int, joinHash: String) {
        withRefresh { rawPostJson("/vaults/$vid/invite/key", JSONObject().put("code", code)
            .put("wrappedKey", wrappedKey).put("keyVersion", keyVersion).put("joinHash", joinHash)) }
    }
    /** (HTTP, blob). blob null = código viejo sin clave. HTTP 404 = el código no existe. */
    suspend fun getInviteKey(code: String): Pair<Int, String?> = withRefresh {
        val (http, bytes) = rawGetBytes("/pair/invite-key/$code")
        if (http !in 200..299) Pair(http, null)
        else { val o = JSONObject(String(bytes)); Pair(http, if (o.isNull("inviteKey")) null else o.getString("inviteKey")) }
    }
    /** Unirse a un grupo por código; devuelve el vaultId. */
    suspend fun accept(code: String, proof: String?): String? = withRefresh {
        val r = rawPostJson("/pair/accept", JSONObject().put("code", code).apply { if (proof != null) put("proof", proof) })
        r.optString("vaultId", null)
    }

    suspend fun vault(vid: String?): VaultResponse = withRefresh {
        val o = getJson(vp("/vault", vid))
        val v = o.optJSONObject("vault")?.let {
            Vault(it.getString("id"), if (it.isNull("name")) null else it.optString("name", null),
                it.getString("status"),
                if (it.isNull("destroyAt")) null else it.optDouble("destroyAt"),
                it.optString("destroyedBy", null),
                it.optBoolean("hasMyKey", false),
                it.optInt("memberCount", 0), it.optInt("maxMembers", 5),
                it.optInt("keyVersion", 0), it.optBoolean("rekeyNeeded", false))
        }
        val me = if (o.isNull("me")) null else o.optString("me", null)
        val members = o.optJSONArray("members")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val items = VaultParser.items(o)
        val alerts = o.optJSONArray("alerts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("userId") } } ?: emptyList()
        VaultResponse(me, v, members, items, alerts, VaultParser.memberNames(o), VaultParser.myName(o), VaultParser.events(o) + VaultParser.events(o, "joins"))
    }

    /** Sube una foto ya cifrada con la DEK de [keyVersion]. Devuelve el HTTP y el cuerpo (ver [Upload]). */
    suspend fun upload(vid: String?, blob: ByteArray, keyVersion: Int): Pair<Int, String> =
        withRefresh { rawPostBytes(vp("/vault/items", vid), blob, "image/jpeg", keyVersion) }
    /** La miniatura de una foto recién subida, cifrada con la misma DEK que ella. */
    suspend fun uploadThumb(vid: String?, id: String, blob: ByteArray, keyVersion: Int) {
        withRefresh { rawPostBytes(vp(Endpoints.thumb(id), vid), blob, "image/jpeg", keyVersion) }
    }
    suspend fun confirm(vid: String?, id: String) { withRefresh { rawPostJson(vp("/vault/items/$id/confirm", vid), JSONObject()) } }
    suspend fun content(vid: String?, id: String): ByteArray? = photo(vid, "/vault/items/$id/content")
    suspend fun thumb(vid: String?, id: String): ByteArray? = photo(vid, Endpoints.thumb(id))
    private suspend fun photo(vid: String?, path: String): ByteArray? = withRefresh {
        val (code, bytes) = rawGetBytes(vp(path, vid))
        if (code in 200..299) bytes else null
    }
    /** Borrado UNILATERAL del grupo. graceSeconds > 0 => diferido cancelable. */
    suspend fun destroy(vid: String?, graceSeconds: Int) { withRefresh { rawPostJson(vp("/vault/destroy", vid), JSONObject().put("graceSeconds", graceSeconds)) } }
    /** Vacía el contenido pero CONSERVA el grupo. */
    suspend fun clear(vid: String?, graceSeconds: Int) { withRefresh { rawPostJson(vp(Endpoints.CLEAR, vid), JSONObject().put("graceSeconds", graceSeconds)) } }
    suspend fun cancelClear(vid: String?) { withRefresh { rawPostJson(vp(Endpoints.CLEAR_CANCEL, vid), JSONObject()) } }
    suspend fun cancelDeleteItem(vid: String?, id: String) { withRefresh { rawPostJson(vp(Endpoints.cancelDeleteItem(id), vid), JSONObject()) } }
    suspend fun cancelDestroy(vid: String?) { withRefresh { rawPostJson(vp("/vault/destroy/cancel", vid), JSONObject()) } }

    // Recuperar la sesión en un móvil nuevo (ver Restore.kt).
    suspend fun newRestoreOptions(): String = withRefresh { rawPostJson("/me/restore/options", JSONObject()).toString() }
    /** Da de alta la llave y quita la anterior de este móvil. Devuelve su id. */
    suspend fun saveRestoreKey(credential: String, old: String?): String = withRefresh {
        rawPostJson("/me/restore", JSONObject().put("credential", credential).put("restoreId", old).put("refreshToken", store?.refresh)).getString("restoreId")
    }
    suspend fun restoreOptions(): String = rawPostJson("/auth/restore/options", JSONObject()).toString()
    /** Entra con la llave. Los términos ya aceptados en esta cuenta no se vuelven a pedir. */
    suspend fun restoreSession(credential: String) {
        val r = rawPostJson("/auth/restore", JSONObject().put("credential", credential))
        myUserId = r.getString("userId")
        store?.terms = if (r.isNull("termsVersion")) null else r.getString("termsVersion")
        store?.restoreId = r.getString("restoreId")   // la que vino del móvil anterior: al crear la de este, el servidor la quita
        store?.refresh = r.getString("refreshToken"); store?.access = r.getString("token")
    }

    suspend fun logout() {
        store?.refresh?.let { rt ->
            try { rawPostJson("/auth/logout", JSONObject().put("refreshToken", rt).put("newsToken", store.newsToken).put("restoreId", store.restoreId)) } catch (_: Exception) {}
        }
        store?.clear()
    }

    /** Llave que solo sirve para preguntar si hay algo nuevo. [old]: la que tenía este móvil, que deja de valer. */
    suspend fun newsToken(old: String?): String = withRefresh { rawPostJson("/me/news-token", JSONObject().put("old", old)).getString("token") }
    suspend fun newsOff(token: String) { rawPostJson("/news/off", JSONObject().put("token", token)) }
    /** Cuándo pasó lo último que hizo otra persona en alguno de mis grupos. No usa la sesión. */
    suspend fun news(token: String): Long = withContext(Dispatchers.IO) {
        val c = open("/news", "GET")
        c.setRequestProperty("Authorization", "Bearer $token")
        val text = String(readBody(c))
        if (c.responseCode !in 200..299) throw HttpError(c.responseCode, text)
        JSONObject(text).getLong("latest")
    }

    /** Última versión del APK publicada, o null si el servidor no la sabe. Se pregunta sin sesión: ver [Updater]. */
    suspend fun appLatest(): String? = withContext(Dispatchers.IO) {
        val c = open("/app/latest", "GET")
        val text = String(readBody(c))
        if (c.responseCode !in 200..299) throw HttpError(c.responseCode, text)
        JSONObject(text).let { if (it.isNull("version")) null else it.getString("version") }
    }

    /** Solicita un código de reset, que llega por correo. */
    suspend fun passwordResetRequest(email: String) {
        runCatching { rawPostJson("/auth/password/reset-request", JSONObject().put("email", email)) }
    }

    /** Confirma el reset con el código y la nueva contraseña. */
    suspend fun passwordResetConfirm(email: String, code: String, newPw: String): Boolean = withContext(Dispatchers.IO) {
        try {
            rawPostJson("/auth/password/reset-confirm", JSONObject()
                .put("email", email).put("code", code).put("newPassword", newPw))
            true
        } catch (e: Exception) { false }
    }
}
