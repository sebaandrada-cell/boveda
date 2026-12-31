package com.appparejas

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Lógica pura (sin Android) para poder testearla en JVM. */
object Grace {
    const val DEFAULT_SECONDS = 60
    fun seconds(enabled: Boolean): Int = if (enabled) DEFAULT_SECONDS else 0
}

/** Ajuste persistente "periodo de gracia" (por defecto activado). */
class GraceSetting(private val get: (String, Boolean) -> Boolean, private val put: (String, Boolean) -> Unit) {
    var enabled: Boolean
        get() = get("grace_enabled", true)
        set(v) = put("grace_enabled", v)
}

/** Términos de uso. Al cambiar [VERSION] la app vuelve a pedir que se acepten. Es la fecha de /terminos y /terms. */
object Terms {
    const val VERSION = "2026-12-23"
    fun accepted(stored: String?): Boolean = stored == VERSION
}

/** Motivos de una denuncia. [key] es lo que entiende el servidor. */
enum class ReportReason(val key: String) {
    MINOR("minor"), CONSENT("consent"), HARASSMENT("harassment"), ILLEGAL("illegal"), OTHER("other")
}

object Report { const val MAX_DETAILS = 1000 }

object Labels {
    fun remaining(deleteAtMs: Double, nowMs: Long): Int = maxOf(0, ((deleteAtMs - nowMs) / 1000).toInt())

    /** Qué enseña el tile. El texto de cada caso está en strings.xml (lo pone la interfaz). */
    fun kind(status: String, confirmedByMe: Boolean, deleteAt: Double?): TileKind = when {
        deleteAt != null -> TileKind.DELETING
        status == "shared" -> TileKind.PHOTO
        confirmedByMe -> TileKind.WAITING
        else -> TileKind.TAP
    }
}

enum class TileKind { PHOTO, DELETING, WAITING, TAP }

object Endpoints {
    const val CLEAR = "/vault/clear"
    const val CLEAR_CANCEL = "/vault/clear/cancel"
    fun deleteItem(id: String, graceSeconds: Int) = "/vault/items/$id?graceSeconds=$graceSeconds"
    fun cancelDeleteItem(id: String) = "/vault/items/$id/delete/cancel"
    fun thumb(id: String) = "/vault/items/$id/thumb"
}

enum class DayKind { TODAY, YESTERDAY, DATE }

/** Las fotos del grupo en el orden en que se enseñan: las más nuevas primero y separadas por el día en que llegaron. */
object Timeline {
    /** [date] es null si el servidor no dice cuándo llegaron. */
    data class Day(val date: LocalDate?, val items: List<Api.Item>)

    /** El servidor las manda de la más antigua a la más nueva; sin fecha se respeta ese orden, al revés. */
    fun sorted(items: List<Api.Item>): List<Api.Item> = items.asReversed().sortedByDescending { it.createdAt ?: Long.MIN_VALUE }

    fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    fun days(items: List<Api.Item>, zone: ZoneId): List<Day> =
        sorted(items).groupBy { i -> i.createdAt?.let { day(it, zone) } }.map { (d, l) -> Day(d, l) }

    fun kind(date: LocalDate, today: LocalDate): DayKind = when (date) {
        today -> DayKind.TODAY
        today.minusDays(1) -> DayKind.YESTERDAY
        else -> DayKind.DATE
    }
}

/** Tamaños de las miniaturas y de lo que se abre en memoria (lógica pura). */
object Thumb {
    const val SIDE = 400                 // lado corto de la miniatura, en píxeles: un cuadro de la cuadrícula
    const val MAX_LONG = 1600            // lado largo como mucho (panorámicas)
    const val MAX_BYTES = 200 * 1024     // el servidor admite 256 KB, ya cifrada

    /** Factor de submuestreo (potencia de 2) con el que el lado corto no baja de [side]. */
    fun sample(w: Int, h: Int, side: Int): Int {
        var s = 1
        while (minOf(w, h) / (s * 2) >= side) s *= 2
        return s
    }

    /** Tamaño de la miniatura de una imagen de [w] x [h]. Nunca la agranda. */
    fun size(w: Int, h: Int): Pair<Int, Int> {
        val f = minOf(1f, SIDE.toFloat() / minOf(w, h), MAX_LONG.toFloat() / maxOf(w, h))
        return maxOf(1, Math.round(w * f)) to maxOf(1, Math.round(h * f))
    }
}

/** Zoom y desplazamiento de la foto (lógica pura). */
object Zoom {
    const val MIN = 1f
    const val MAX = 5f
    const val DOUBLE_TAP = 2.5f
    fun scale(current: Float, gesture: Float): Float = (current * gesture).coerceIn(MIN, MAX)
    /** Desplazamiento permitido: nunca más allá de los bordes de la imagen ampliada. */
    fun pan(offset: Float, scale: Float, size: Float): Float {
        val max = (scale - 1f) * size / 2f
        return offset.coerceIn(-max, max)
    }
    fun doubleTap(current: Float): Float = if (current > MIN) MIN else DOUBLE_TAP
}

object Dates {
    /** Fecha del calendario (UTC, ms) => "ddMMyyyy". */
    fun digitsFromUtcMillis(ms: Long): String {
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }
        return "%02d%02d%04d".format(c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.YEAR))
    }
    fun isSelectable(utcMillis: Long, nowMs: Long): Boolean = utcMillis <= nowMs
}

object Invite {
    /** Motivo por el que no hay código, según el HTTP (-1 = sin red). null = todo bien. */
    fun error(http: Int): InviteError? = when {
        http in 200..299 -> null
        http == 409 -> InviteError.FULL
        http == 401 -> InviteError.SESSION
        http == 404 -> InviteError.NOT_FOUND
        else -> InviteError.NETWORK
    }
    fun sheetVisible(code: String?, error: String?): Boolean = code != null || error != null
    /** "AB12CD34" -> "AB12 CD34" (más fácil de leer y dictar). */
    fun grouped(code: String): String = code.chunked(4).joinToString(" ")
    /** Para mostrar: un código largo se parte en dos líneas de tres grupos. */
    fun display(code: String): String =
        if (code.length <= 8) grouped(code)
        else code.chunked(12).joinToString("\n") { grouped(it) }
}

enum class InviteError { FULL, SESSION, NOT_FOUND, NETWORK }

enum class StatusKind { NONE, DELETING, SCREENSHOT, NOTICE, NAME_HINT }

/** Una sola franja de estado a la vez; esta es la prioridad (lo accionable primero). */
object Status {
    fun pick(screenshot: Boolean, deleting: Int, notice: String?, needsName: Boolean): StatusKind = when {
        deleting > 0 -> StatusKind.DELETING
        screenshot -> StatusKind.SCREENSHOT
        notice != null -> StatusKind.NOTICE
        needsName -> StatusKind.NAME_HINT
        else -> StatusKind.NONE
    }
}

object Names {
    const val MAX = 40
    fun clean(n: String): String = n.replace(Regex("\\s+"), " ").trim().take(MAX)

    /**
     * "Ana (you), Beto": nombres del grupo; sin nombre => "Member N" (N = posición).
     * [you] y [member] llegan traducidos desde la interfaz; los valores por defecto son el inglés.
     */
    fun header(members: List<Api.Member>, myId: String?, you: String = "you",
               member: (Int) -> String = { "Member $it" }): String =
        members.mapIndexed { i, m ->
            val base = m.name?.takeIf { it.isNotBlank() } ?: member(i + 1)
            if (m.userId == myId && !m.name.isNullOrBlank()) "$base ($you)" else base
        }.joinToString(", ")
}

/** Nombre de un integrante para mostrarlo; sin nombre => "Member N" (N = posición en el grupo). */
fun Names.of(members: List<Api.Member>, userId: String, member: (Int) -> String = { "Member $it" }): String {
    val i = members.indexOfFirst { it.userId == userId }
    val name = members.getOrNull(i)?.name?.takeIf { it.isNotBlank() }
    return name ?: member(if (i >= 0) i + 1 else members.size + 1)
}

object VaultParser {
    fun memberNames(o: JSONObject): List<Api.Member> {
        val a = o.optJSONArray("memberNames") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val m = a.getJSONObject(i)
            Api.Member(m.getString("userId"), if (m.isNull("name")) null else m.getString("name"))
        }
    }
    fun myName(o: JSONObject): String? = if (o.isNull("myName")) null else o.optString("myName", null)

    fun items(o: JSONObject): List<Api.Item> {
        val a = o.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val it = a.getJSONObject(i)
            Api.Item(it.getString("id"), it.getString("status"), it.getString("uploader"),
                it.getString("mime"), it.getBoolean("confirmedByMe"), it.getInt("confirmations"),
                if (it.isNull("deleteAt")) null else it.getDouble("deleteAt"),
                if (it.isNull("deletedBy")) null else it.getString("deletedBy"),
                it.optInt("keyVersion", 0), it.optLong("createdAt").takeIf { at -> at > 0 }, it.optBoolean("hasThumb", false))
        }
    }

    /** [key]: "events" (quién salió) o "joins" (quién entró; los servidores antiguos no lo mandan). */
    fun events(o: JSONObject, key: String = "events"): List<Api.Event> {
        val a = o.optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).map { i ->
            val e = a.getJSONObject(i)
            Api.Event(e.getString("kind"), e.getString("by"), e.getString("userId"),
                if (e.isNull("name")) null else e.getString("name"), e.getDouble("at"))
        }
    }
}

/** Quién tiene la clave del grupo, para avisar antes de que se pierda y para no esperar a quien ya no puede darla. */
enum class KeyHolders { NOBODY, ONLY_ME, OTHERS;
    companion object {
        /** Sin lista (falló la red) no se afirma nada: OTHERS. ONLY_ME solo si hay alguien más en el grupo. */
        fun of(myId: String?, members: List<Api.MemberKey>): KeyHolders = when {
            members.isEmpty() -> OTHERS
            members.none { it.hasKey } -> NOBODY
            members.size > 1 && members.none { it.hasKey && it.userId != myId } -> ONLY_ME
            else -> OTHERS
        }
    }
}

/**
 * La clave pública de cada integrante, tal como este teléfono la vio la primera vez. El servidor reparte las
 * claves públicas; si más adelante da otra distinta para la misma persona, no se le sella nada (ver
 * docs/E2EE-SPEC.md). Sin dependencias de Android para poder probarlo en JVM.
 */
object KeyPins {
    /** Integrantes cuya clave ya no es la que se recordaba. La mía no se mira: sale del teléfono, no del servidor. */
    fun changed(pins: Map<String, String>, members: List<Api.MemberKey>, myId: String?): List<String> =
        members.filter { m -> m.userId != myId && m.publicKey != null && pins[m.userId].let { it != null && it != m.publicKey } }
            .map { it.userId }

    /** Añade a quien aún no estaba. Una clave ya recordada no se cambia nunca. */
    fun learn(pins: Map<String, String>, members: List<Api.MemberKey>, myId: String?): Map<String, String> =
        pins + members.filter { it.userId != myId && it.publicKey != null && it.userId !in pins }
            .associate { it.userId to it.publicKey!! }
}

/**
 * Rotación de la clave del grupo cuando alguien sale (ver docs/E2EE-SPEC.md). Sin dependencias de
 * Android para poder probarlo en JVM.
 */
object KeyRotation {
    /**
     * A quién sellar la DEK nueva: exactamente a quien tenía la anterior (el servidor lo exige). null si a
     * alguien de ellos le falta la clave pública, o si yo no estoy entre ellos (no puedo rotar).
     */
    fun recipients(myId: String?, members: List<Api.MemberKey>): List<Api.MemberKey>? {
        val holders = members.filter { it.hasKey }
        if (myId == null || holders.none { it.userId == myId } || holders.any { it.publicKey == null }) return null
        return holders
    }

    /**
     * DEK de la versión [target] bajando desde la vigente ([current], [dek]) por la cadena: chain[v] es la
     * DEK(v-1) cifrada con la DEK(v). null si falta un eslabón o la versión es posterior a la vigente.
     */
    fun walk(target: Int, current: Int, dek: ByteArray, chain: Map<Int, String>,
             unwrap: (ByteArray, String) -> ByteArray): ByteArray? {
        if (target > current || target < 0) return null
        var k = dek
        for (v in current downTo target + 1) k = unwrap(k, chain[v] ?: return null)
        return k
    }
}

enum class UploadResult { OK, KEY_CHANGED, GROUP_FULL, TOO_MANY, TOO_BIG, UNREADABLE, FAILED }

/** Qué pasó con una foto subida, según la respuesta del servidor. */
object Upload {
    const val PICK_MAX = 20   // fotos que se pueden elegir de una vez
    fun result(http: Int, body: String): UploadResult = when {
        http in 200..299 -> UploadResult.OK
        http == 409 && body.contains("vault_items_limit") -> UploadResult.GROUP_FULL
        http == 409 -> UploadResult.KEY_CHANGED
        http == 413 -> UploadResult.TOO_BIG
        http == 429 -> UploadResult.TOO_MANY
        else -> UploadResult.FAILED
    }
}

/**
 * Fotos elegidas para subir a [group], de una en una; [left] empieza por la que se está subiendo. Una foto que no se
 * puede subir se salta. Lo que afecta a todas (sin conexión, demasiadas seguidas) para la subida en [stopped] y guarda el resto.
 */
data class Sending<T>(val group: String, val left: List<T>, val sent: Int = 0, val skipped: Int = 0, val stopped: UploadResult? = null) {
    val running get() = stopped == null && left.isNotEmpty()
    val total get() = sent + skipped + left.size
    val position get() = minOf(sent + skipped + 1, total)
    fun after(r: UploadResult): Sending<T> = when (r) {
        UploadResult.OK -> copy(left = left.drop(1), sent = sent + 1)
        UploadResult.TOO_BIG, UploadResult.UNREADABLE -> copy(left = left.drop(1), skipped = skipped + 1)
        else -> copy(stopped = r)
    }
    /** Volver a empezar con las que faltan y, si se han elegido más, también con esas. */
    fun resume(more: List<T> = emptyList()): Sending<T> = Sending(group, (left + more).distinct())
    /** Quitar las que esperan. La que se está subiendo termina. */
    fun cancel(): Sending<T> = copy(left = left.take(1))
}

/** El aviso más reciente de alguien que entró o salió del grupo, si es de las últimas 24 horas. */
object GroupEvents {
    private const val WINDOW_MS = 24L * 60 * 60 * 1000
    fun latest(events: List<Api.Event>, now: Long, myId: String? = null): Api.Event? =
        events.filter { it.kind != "joined" || it.userId != myId }.maxByOrNull { it.at }?.takeIf { now - it.at.toLong() < WINDOW_MS }
}

/** Un miembro del grupo visto desde quien reparte la clave. */
data class KeyCandidate(val userId: String, val hasKey: Boolean, val hasPublicKey: Boolean)

/** Quién del grupo espera la clave. Se muestra para aprobarlo a mano; la app nunca la entrega sola. */
object KeyShare {
    fun recipients(myId: String?, members: List<KeyCandidate>): List<String> =
        members.filter { it.userId != myId && !it.hasKey && it.hasPublicKey }.map { it.userId }
}

enum class RecoveryStep { NOTHING, SHOW_PENDING, CREATE }

/** Qué hacer con el código de recuperación al entrar. */
object RecoveryCode {
    /**
     * [onServer]: el servidor ya guarda la copia de la clave. [pendingOpens]: hay un código sin confirmar en
     * este teléfono y abre esa copia (si no la abre, es de otra cuenta y no se enseña).
     */
    fun next(onServer: Boolean, pendingOpens: Boolean): RecoveryStep = when {
        !onServer -> RecoveryStep.CREATE
        pendingOpens -> RecoveryStep.SHOW_PENDING
        else -> RecoveryStep.NOTHING
    }
}

/**
 * Cómo se escribe el código de recuperación (16 bytes): 26 caracteres sin letras que se confundan, en grupos de
 * cuatro. Hasta la 0.24.0 era Base64 (acababa en «==»); esos códigos se siguen aceptando.
 */
object RecoveryText {
    private const val BYTES = 16
    private const val CHARS = 26
    private const val OLD_CHARS = 22   // Base64 de 16 bytes, sin los «=» del final

    fun encode(secret: ByteArray): String = InviteKey.encode(secret).chunked(4).joinToString("-")

    /** Para mostrarlo: en dos líneas, partido siempre por el mismo sitio. */
    fun display(code: String): String = code.split("-").chunked(4).joinToString("\n") { it.joinToString("-") }

    fun decode(raw: String): ByteArray? {
        val n = InviteKey.normalize(raw)
        if (n.length == CHARS) return InviteKey.decode(n, BYTES)
        val old = raw.filterNot { it.isWhitespace() }.trimEnd('=')
        if (old.length != OLD_CHARS) return null
        return try { java.util.Base64.getDecoder().decode("$old==").takeIf { it.size == BYTES } } catch (e: IllegalArgumentException) { null }
    }
}

/** «Recordármelo mañana»: la pantalla del código de recuperación deja de salir durante un día. */
object RecoverySnooze {
    const val MS = 24L * 60 * 60 * 1000
    /** [until] = 0 si no se aplazó. Un reloj que se atrasa no lo alarga más de un día. */
    fun active(until: Long, now: Long): Boolean = now < until && until - now <= MS
}

/** Cuándo volver a pedir la huella al regresar a la app. */
object Relock {
    private const val AWAY_MS = 30_000L
    private const val PICKING_MS = 5 * 60_000L   // haciendo o eligiendo una foto para subirla
    fun needed(leftAt: Long?, now: Long, picking: Boolean): Boolean =
        leftAt != null && now - leftAt >= (if (picking) PICKING_MS else AWAY_MS)
}

/** Avisos sin contenido (lógica pura; lo demás, en News.kt). Las horas son siempre las del servidor. */
object News {
    const val EVERY_MS = 30 * 60_000L
    private const val RENEW_MS = 7L * 24 * 60 * 60 * 1000   // la llave dura 30 días en el servidor

    /** [told]: lo último de lo que ya se avisó o que ya se pudo ver con la app abierta. */
    fun tell(latest: Long, told: Long, visible: Boolean): Boolean = !visible && latest > told

    fun renew(token: String?, since: Long, now: Long): Boolean = token == null || now - since !in 0..RENEW_MS

    /**
     * Lo último visto en cada grupo. Un grupo del que no se sabía nada empieza al día, para que no salgan todos con
     * novedades la primera vez; los que ya no están se olvidan. [open] es el que está abierto en pantalla.
     */
    fun seen(before: Map<String, Long>, now: List<Api.VaultSummary>, open: String?): Map<String, Long> =
        now.associate { v -> v.id to (if (v.id == open) v.latestAt else before[v.id] ?: v.latestAt) }

    fun fresh(v: Api.VaultSummary, seen: Map<String, Long>): Boolean = v.latestAt > (seen[v.id] ?: v.latestAt)
}

/** Renovación de la sesión. */
object Session {
    /** Solo un rechazo del servidor cierra la sesión; un corte, un 429 o un 5xx no. */
    fun rejected(http: Int): Boolean = http == 400 || http == 401
}

/** Fase del aviso de versión nueva. DOWNLOAD es la del APK, que se baja a mano. Los textos, en strings.xml (ver Texts.kt). */
enum class UpdateStage { NONE, AVAILABLE, DOWNLOADING, READY, DOWNLOAD }

object AppVersion {
    /** ¿Es [latest] posterior a [mine]? Con algo que no sea una versión, no. */
    fun newer(latest: String?, mine: String): Boolean {
        val a = parts(latest) ?: return false
        val b = parts(mine) ?: return false
        return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
    }

    private fun parts(v: String?): List<Int>? =
        v?.split(".")?.map { it.toIntOrNull() ?: return null }?.takeIf { it.size == 3 }
}

/** Cuándo cambiar la llave que recupera la sesión en un móvil nuevo. El servidor la olvida al año de crearla. */
object RestoreTiming {
    const val RENEW_MS = 30L * 24 * 60 * 60 * 1000
    /** Lo más que espera la primera pantalla a saber si hay una. */
    const val WAIT_MS = 10_000L
    /** Esperas antes de cada intento de crearla. */
    val RETRY_MS = listOf(0L, 20_000L, 60_000L)
    fun renew(id: String?, since: Long, now: Long): Boolean = id == null || now < since || now - since > RENEW_MS
}
