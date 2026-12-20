// API.swift — Cliente de red + modelo de sesion observable.
// Refleja los endpoints del backend. Tokens guardados en Keychain; renovacion automatica en 401.

import SwiftUI
import CryptoKit

// MARK: - Modelos
struct VaultInfo: Codable { let id: String; let name: String?; let status: String; let destroyAt: Double?; let destroyedBy: String?; let hasMyKey: Bool?; let memberCount: Int?; let maxMembers: Int? }
struct VaultSummary: Codable, Identifiable { let id: String; let name: String?; let status: String; let memberCount: Int; let maxMembers: Int }
struct VaultsResponse: Codable { let vaults: [VaultSummary]; let maxVaults: Int }
struct Item: Codable, Identifiable {
    let id: String; let status: String; let uploader: String; let mime: String
    let confirmedByMe: Bool; let confirmations: Int
}
struct ScreenshotAlert: Codable { let userId: String; let at: Double }
struct MemberName: Codable { let userId: String; let name: String? }
struct VaultResponse: Codable { let me: String?; let vault: VaultInfo?; let members: [String]?; let memberNames: [MemberName]?; let items: [Item]?; let alerts: [ScreenshotAlert]? }
struct Member: Codable { let userId: String; let publicKey: String?; let hasKey: Bool }

/// Texto en español o inglés según el idioma del teléfono (la app iOS aún no tiene catálogo de cadenas).
func tr(_ es: String, _ en: String) -> String {
    (Locale.preferredLanguages.first ?? "es").hasPrefix("en") ? en : es
}

/// Integrantes que esperan la clave del grupo: no soy yo, no la tienen y ya subieron su clave pública.
/// Solo se listan; la clave se da a mano con «Dar acceso» (igual que Android y el cliente web).
enum KeyShare {
    static func pending(me: String?, members: [Member]) -> [String] {
        members.filter { $0.userId != me && !$0.hasKey && $0.publicKey != nil }.map(\.userId)
    }
}
struct MembersResponse: Codable { let members: [Member] }

// Error que indica "no autorizado" para disparar el refresh.
struct Unauthorized: Error {}

// MARK: - Sesion
@MainActor
final class Session: ObservableObject {
    // Base URL por configuración de build:
    //   DEBUG   → backend local (simulador). En un iPhone físico cambialo por la IP LAN de tu Mac.
    //   RELEASE → dominio público HTTPS de producción (cambiá por el tuyo tras desplegar).
    // localhost en un teléfono físico es el propio teléfono; por eso solo sirve en el simulador.
    #if DEBUG
    static let baseURL = URL(string: "http://localhost:3000")!
    #else
    static let baseURL = URL(string: "https://parejas.duckdns.org")!
    #endif

    @Published var token: String?          // access JWT (en memoria; respaldado en Keychain)
    @Published var vaults: [VaultSummary] = []   // grupos del usuario
    @Published var currentVaultId: String?       // grupo seleccionado (nil = lista de grupos)
    @Published var inviteCode: String?           // código del grupo actual para sumar gente
    @Published var pendingVerifyEmail: String?
    @Published var vault: VaultInfo?
    @Published var members: [String] = []
    @Published var memberNames: [String: String] = [:]   // userId → nombre visible
    /// Integrantes que esperan la clave. Nunca se les da sola: un código filtrado o un servidor
    /// comprometido podría colar a alguien, así que alguien del grupo la aprueba a mano.
    @Published var pendingMembers: [String] = []
    @Published var items: [Item] = []
    @Published var alerts: [ScreenshotAlert] = []   // avisos de captura de pantalla del grupo
    @Published var errorMessage: String?

    private var refreshToken: String?
    @Published var myUserId: String?        // id del usuario actual (para saber quién inició el borrado)
    private var dek: SymmetricKey?          // DEK del grupo actual en memoria (E2EE; nunca se persiste)
    private var dekVersion: Int?            // versión de la DEK que devolvió el servidor (cambia al rotar)

    // Agrega ?vaultId= a las rutas de un grupo.
    private func vp(_ path: String) -> String {
        guard let id = currentVaultId else { return path }
        return path + (path.contains("?") ? "&" : "?") + "vaultId=" + id
    }

    // Recuperacion E2EE
    @Published var recoveryPhraseToShow: String?   // se muestra UNA vez tras crear la cuenta
    @Published var needsRecovery = false           // dispositivo nuevo: hay que ingresar la frase
    @Published var pendingPasswordResetEmail: String?
    private var cachedWrappedPrivateKey: String?

    init() {
        // Restaurar sesion desde el Keychain al abrir la app.
        token = Keychain.get("access")
        refreshToken = Keychain.get("refresh")
    }

    private var api: API { API(baseURL: Self.baseURL, token: token) }

    private func store(access: String?, refresh: String?) {
        token = access; refreshToken = refresh
        Keychain.set(access, for: "access")
        Keychain.set(refresh, for: "refresh")
    }

    // MARK: Auth
    /// Registro: email + contraseña + fecha (yyyy-MM-dd). El servidor valida edad ≥ 18 y unicidad.
    func register(email: String, password: String, birthDate: String) async {
        do {
            let salt = E2EE.newPwSalt()
            let wrappedPw = try E2EE.wrapPrivateKey(withPassword: password, salt: salt)
            let r = try await API(baseURL: Self.baseURL, token: nil)
                .post("/auth/register", body: ["email": email, "password": password, "birthDate": birthDate,
                                               "publicKey": E2EE.myPublicKeyB64(),
                                               "wrappedPrivateKeyPw": wrappedPw, "pwSalt": salt.base64EncodedString()])

            if let needsVerify = r["needsVerification"] as? Bool, needsVerify {
                pendingVerifyEmail = email
                errorMessage = nil
            } else {
                // Caso legacy o auto-login (si se desactiva verificacion en server)
                myUserId = r["userId"] as? String
                store(access: r["token"] as? String, refresh: r["refreshToken"] as? String)
                await syncIdentity()
                await refresh()
            }
        } catch { errorMessage = "No se pudo crear la cuenta (¿email ya usado o contraseña corta?)." }
    }

    /// Verifica el email con el código.
    func verifyEmail(code: String) async {
        guard let email = pendingVerifyEmail else { return }
        do {
            let r = try await API(baseURL: Self.baseURL, token: nil)
                .post("/auth/verify", body: ["email": email, "code": code])
            myUserId = r["userId"] as? String
            store(access: r["token"] as? String, refresh: r["refreshToken"] as? String)
            pendingVerifyEmail = nil
            errorMessage = nil
            await syncIdentity()
            await refresh()
        } catch { errorMessage = "Código incorrecto o vencido." }
    }

    func resendVerification() async {
        guard let email = pendingVerifyEmail else { return }
        do {
            _ = try await API(baseURL: Self.baseURL, token: nil).post("/auth/resend", body: ["email": email])
            errorMessage = "Código reenviado."
        } catch { errorMessage = "No se pudo reenviar el código." }
    }

    // SSO (Google / Apple). Si falta la fecha de nacimiento para un usuario nuevo, se pide y reintenta.
    @Published var ssoNeedsBirthdate = false
    private var pendingSSO: (provider: String, idToken: String)?

    func ssoLogin(provider: String, idToken: String, birthDate: String? = nil) async {
        do {
            var body: [String: Any] = ["provider": provider, "idToken": idToken, "publicKey": E2EE.myPublicKeyB64()]
            if let bd = birthDate { body["birthDate"] = bd }
            let r = try await API(baseURL: Self.baseURL, token: nil).post("/auth/sso", body: body)
            myUserId = r["userId"] as? String
            store(access: r["token"] as? String, refresh: r["refreshToken"] as? String)
            pendingSSO = nil; ssoNeedsBirthdate = false
            await syncIdentity(); await refresh()
        } catch {
            if "\(error)".contains("birth_date_required") {
                pendingSSO = (provider, idToken); ssoNeedsBirthdate = true   // pedir DOB y reintentar
            } else { errorMessage = "No se pudo iniciar sesión con \(provider)." }
        }
    }
    /// Completa el SSO de un usuario nuevo con su fecha de nacimiento (18+).
    func completeSSO(birthDate: String) async {
        guard let p = pendingSSO else { return }
        await ssoLogin(provider: p.provider, idToken: p.idToken, birthDate: birthDate)
    }

    /// Login con email + contraseña. Restaura la clave privada con la contraseña (otro dispositivo).
    func login(email: String, password: String) async {
        do {
            let r = try await API(baseURL: Self.baseURL, token: nil)
                .post("/auth/login", body: ["email": email, "password": password])
            myUserId = r["userId"] as? String
            store(access: r["token"] as? String, refresh: r["refreshToken"] as? String)
            if let wrapped = r["wrappedPrivateKeyPw"] as? String,
               let saltB64 = r["pwSalt"] as? String, let salt = Data(base64Encoded: saltB64) {
                // Restaura la clave privada → myPublicKeyB64() pasa a derivar la pública correcta.
                try? E2EE.restorePrivateKey(wrappedB64: wrapped, password: password, salt: salt)
            }
            await refresh()
        } catch {
            let msg = "\(error)"
            if msg.contains("email_not_verified") {
                pendingVerifyEmail = email
                await resendVerification()
                errorMessage = "Verificá tu email para entrar. Te enviamos un código."
            } else {
                errorMessage = "Email o contraseña incorrectos."
            }
        }
    }

    /// Tras iniciar sesión, alinea la identidad criptográfica:
    /// - dispositivo nuevo (la clave del servidor no es la local) → pide la frase de recuperación;
    /// - cuenta sin recuperación configurada → la crea y muestra la frase una vez.
    private func syncIdentity() async {
        guard let data = try? await authed({ try await $0.getRaw("/auth/recovery") }),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        let serverPub = obj["publicKey"] as? String
        cachedWrappedPrivateKey = obj["wrappedPrivateKey"] as? String
        let myPub = E2EE.myPublicKeyB64()
        if let serverPub, serverPub != myPub {
            needsRecovery = true                 // este dispositivo no tiene la clave correcta
            return
        }
        if cachedWrappedPrivateKey == nil {      // primera vez: crear frase de recuperación
            let secret = E2EE.newRecoverySecret()
            if let wrapped = try? E2EE.wrapPrivateKey(with: secret) {
                _ = try? await authed { try await $0.post("/auth/recovery", body: ["wrappedPrivateKey": wrapped]) }
                recoveryPhraseToShow = secret.base64EncodedString()   // UX prod: 12 palabras BIP39
            }
        }
    }

    /// Restaura la clave privada en un dispositivo nuevo a partir de la frase de recuperación.
    func restore(phraseBase64: String) async {
        guard let secret = Data(base64Encoded: phraseBase64) else { errorMessage = "Frase inválida"; return }
        if cachedWrappedPrivateKey == nil {
            if let data = try? await authed({ try await $0.getRaw("/auth/recovery") }),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                cachedWrappedPrivateKey = obj["wrappedPrivateKey"] as? String
            }
        }
        guard let wrapped = cachedWrappedPrivateKey else { errorMessage = "No hay copia de recuperación"; return }
        do {
            try E2EE.restorePrivateKey(wrappedB64: wrapped, secret: secret)
            needsRecovery = false
            await refresh()
        } catch { errorMessage = "La frase no coincide" }
    }

    /// Ejecuta una llamada autenticada; si da 401, intenta refrescar el token UNA vez y reintenta.
    private func authed<T>(_ block: (API) async throws -> T) async throws -> T {
        do { return try await block(api) }
        catch is Unauthorized {
            guard await tryRefresh() else { logout(); throw Unauthorized() }
            return try await block(api)
        }
    }

    private func tryRefresh() async -> Bool {
        guard let rt = refreshToken else { return false }
        do {
            let r = try await API(baseURL: Self.baseURL, token: nil)
                .post("/auth/refresh", body: ["refreshToken": rt])
            guard let access = r["token"] as? String, let newRefresh = r["refreshToken"] as? String else { return false }
            store(access: access, refresh: newRefresh)
            return true
        } catch { return false }
    }

    // MARK: Grupos
    /// Crea un grupo nuevo, genera su DEK y entra en él.
    func createGroup(name: String) async {
        do {
            let r = try await authed { try await $0.post("/vaults", body: ["name": name]) }
            currentVaultId = r["vaultId"] as? String
            inviteCode = r["inviteCode"] as? String
            let newDek = E2EE.newDEK()
            if let me = myUserId {
                let sealed = try E2EE.seal(dek: newDek, toPublicKeyB64: E2EE.myPublicKeyB64())
                _ = try await authed { try await $0.post(vp("/vault/keys"), body: ["forUserId": me, "wrappedDek": sealed]) }
            }
            dek = newDek
            await refresh()
        } catch { errorMessage = "No se pudo crear el grupo." }
    }
    func joinGroup(code: String) async {
        do {
            let r = try await authed { try await $0.post("/pair/accept", body: ["code": code.uppercased()]) }
            currentVaultId = r["vaultId"] as? String; dek = nil; dekVersion = nil; pendingMembers = []
            await refresh()
        } catch { errorMessage = "Código inválido, grupo lleno o ya sos integrante." }
    }
    func enterGroup(_ id: String) async { currentVaultId = id; dek = nil; dekVersion = nil; pendingMembers = []; inviteCode = nil; await refresh() }
    func leaveToGroups() { currentVaultId = nil; dek = nil; dekVersion = nil; pendingMembers = []; inviteCode = nil; vault = nil; Task { await refresh() } }
    /// Obtiene el código de invitación del grupo actual (para sumar gente, hasta el máximo).
    func showInviteCode() async {
        guard let id = currentVaultId else { return }
        do {
            let data = try await authed { try await $0.getRaw("/vaults/\(id)/invite") }
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                inviteCode = obj["inviteCode"] as? String
            }
        } catch { errorMessage = "El grupo está completo o no se pudo obtener el código." }
    }

    // MARK: Refresco
    func refresh() async {
        guard token != nil else { return }
        // 1) Lista de grupos
        guard let gdata = try? await authed({ try await $0.getRaw("/vaults") }),
              let gresp = try? JSONDecoder().decode(VaultsResponse.self, from: gdata) else { return }
        vaults = gresp.vaults
        // 2) ¿Estoy en un grupo válido?
        guard let id = currentVaultId, vaults.contains(where: { $0.id == id }) else {
            currentVaultId = nil; dek = nil; dekVersion = nil; vault = nil; pendingMembers = []; return
        }
        // 3) Detalle del grupo actual
        do {
            let data = try await authed { try await $0.getRaw(vp("/vault")) }
            let resp = try JSONDecoder().decode(VaultResponse.self, from: data)
            if let me = resp.me { myUserId = me }
            vault = resp.vault; members = resp.members ?? []; items = resp.items ?? []; alerts = resp.alerts ?? []
            memberNames = Dictionary((resp.memberNames ?? []).compactMap { m in m.name.map { (m.userId, $0) } },
                                     uniquingKeysWith: { a, _ in a })
            if vault?.status == "destroyed" { currentVaultId = nil; vault = nil; dek = nil; pendingMembers = []; return }
            await syncKeys()
        } catch { currentVaultId = nil; vault = nil; pendingMembers = [] }
    }

    /// Sincroniza las claves E2EE del grupo actual: obtiene mi DEK y lista quién espera la suya.
    /// No reparte la clave a nadie por su cuenta: eso lo hace `grantKey` cuando alguien lo aprueba.
    private func syncKeys() async {
        guard vault != nil, vault?.status != "destroyed" else { dek = nil; pendingMembers = []; return }
        if dek == nil {
            if let data = try? await authed({ try await $0.getRaw(vp("/vault/key")) }),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let wrapped = obj["wrappedDek"] as? String {
                dek = try? E2EE.open(sealedB64: wrapped)
                dekVersion = obj["keyVersion"] as? Int
            }
        }
        guard dek != nil else { pendingMembers = []; return }
        if let data = try? await authed({ try await $0.getRaw(vp("/vault/members")) }),
           let resp = try? JSONDecoder().decode(MembersResponse.self, from: data) {
            pendingMembers = KeyShare.pending(me: myUserId, members: resp.members)
        }
    }

    /// Da la clave del grupo a UN integrante, solo cuando alguien del grupo lo aprueba a mano.
    func grantKey(_ userId: String) async {
        guard let dek else { return }
        do {
            let data = try await authed { try await $0.getRaw(vp("/vault/members")) }
            let resp = try JSONDecoder().decode(MembersResponse.self, from: data)
            guard let m = resp.members.first(where: { $0.userId == userId && !$0.hasKey }), let pub = m.publicKey else {
                await refresh(); return
            }
            var body: [String: Any] = ["forUserId": userId, "wrappedDek": try E2EE.seal(dek: dek, toPublicKeyB64: pub)]
            if let v = dekVersion { body["keyVersion"] = v }
            let request = body
            _ = try await authed { try await $0.post(vp("/vault/keys"), body: request) }
        } catch { errorMessage = tr("No se pudo dar acceso. Inténtalo otra vez.", "Couldn't give access. Try again.") }
        await refresh()
    }

    /// Nombre visible de un integrante, o un trozo de su id si no puso nombre.
    func displayName(_ userId: String) -> String {
        memberNames[userId] ?? tr("Alguien", "Someone") + " (" + String(userId.prefix(6)) + ")"
    }

    func upload(_ jpeg: Data) async {
        guard let dek else { errorMessage = "Esperando la clave del grupo…"; return }
        do {
            let ciphertext = try E2EE.encryptPhoto(jpeg, dek: dek)   // se cifra ANTES de subir
            _ = try await authed { try await $0.postRaw(vp("/vault/items"), data: ciphertext, mime: "image/jpeg") }
            await refresh()
        } catch { errorMessage = error.localizedDescription }
    }
    func confirm(_ id: String) async {
        do { _ = try await authed { try await $0.post(vp("/vault/items/\(id)/confirm"), body: [:]) }; await refresh() }
        catch { errorMessage = error.localizedDescription }
    }
    /// Borrado selectivo: borra UNA foto (unilateral). Las demás permanecen.
    func deleteItem(_ id: String) async {
        do { _ = try await authed { try await $0.delete(vp("/vault/items/\(id)")) }; await refresh() }
        catch { errorMessage = error.localizedDescription }
    }
    /// Baja el ciphertext y lo descifra localmente con la DEK del grupo.
    func content(_ id: String) async -> Data? {
        guard let dek else { return nil }
        guard let blob = try? await authed({ try await $0.getRaw(vp("/vault/items/\(id)/content")) }) else { return nil }
        return try? E2EE.decryptPhoto(blob, dek: dek)
    }

    /// Borrado UNILATERAL del grupo. graceSeconds > 0 => diferido cancelable.
    func destroy(graceSeconds: Int) async {
        do { _ = try await authed { try await $0.post(vp("/vault/destroy"), body: ["graceSeconds": graceSeconds]) }; await refresh() }
        catch { errorMessage = error.localizedDescription }
    }
    func cancelDestroy() async {
        do { _ = try await authed { try await $0.post(vp("/vault/destroy/cancel"), body: [:]) }; await refresh() }
        catch { errorMessage = error.localizedDescription }
    }
    /// Reporta una captura de pantalla detectada (avisa a todo el grupo).
    func reportScreenshot() async {
        _ = try? await authed { try await $0.post(vp("/vault/screenshot"), body: [:]) }
    }

    func logout() {
        if let rt = refreshToken {
            Task { _ = try? await API(baseURL: Self.baseURL, token: nil).post("/auth/logout", body: ["refreshToken": rt]) }
        }
        store(access: nil, refresh: nil)
        vaults = []; currentVaultId = nil; inviteCode = nil; vault = nil; items = []; dek = nil
        dekVersion = nil; pendingMembers = []; memberNames = [:]
        // Nota: la clave privada X25519 se mantiene en el Keychain para poder reabrir
        // las DEK existentes si el mismo usuario vuelve a iniciar sesión en este dispositivo.
    }

    /// Borra la cuenta del usuario en el servidor y limpia la sesión local.
    func deleteAccount() async {
        do {
            _ = try await authed { try await $0.post("/auth/delete-account", body: [:]) }
            logout()
        } catch { errorMessage = "No se pudo borrar la cuenta." }
    }

    // MARK: Password Recovery
    func requestPasswordReset(email: String) async {
        do {
            _ = try await API(baseURL: Self.baseURL, token: nil).post("/auth/password/reset-request", body: ["email": email])
            pendingPasswordResetEmail = email
            errorMessage = nil
        } catch { errorMessage = "No se pudo solicitar el cambio de contraseña." }
    }

    func confirmPasswordReset(code: String, newPw: String) async {
        guard let email = pendingPasswordResetEmail else { return }
        do {
            _ = try await API(baseURL: Self.baseURL, token: nil)
                .post("/auth/password/reset-confirm", body: ["email": email, "code": code, "newPassword": newPw])
            pendingPasswordResetEmail = nil
            errorMessage = "Contraseña cambiada. Iniciá sesión con la nueva."
        } catch { errorMessage = "Código incorrecto o vencido." }
    }
}

// MARK: - HTTP minimo
struct API {
    let baseURL: URL
    let token: String?

    private func request(_ path: String, method: String) -> URLRequest {
        // Concatena la ruta (preserva el query string "?vaultId=..."; appendingPathComponent lo rompería).
        let url = URL(string: baseURL.absoluteString + path) ?? baseURL
        var r = URLRequest(url: url)
        r.httpMethod = method
        if let token { r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        return r
    }

    @discardableResult
    func post(_ path: String, body: [String: Any]) async throws -> [String: Any] {
        var r = request(path, method: "POST")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, resp) = try await URLSession.shared.data(for: r)
        try Self.check(resp, data)
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    func postRaw(_ path: String, data: Data, mime: String) async throws -> Data {
        var r = request(path, method: "POST")
        r.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        r.setValue(mime, forHTTPHeaderField: "X-Mime")
        r.httpBody = data
        let (out, resp) = try await URLSession.shared.data(for: r)
        try Self.check(resp, out); return out
    }

    func getRaw(_ path: String) async throws -> Data {
        let (data, resp) = try await URLSession.shared.data(for: request(path, method: "GET"))
        try Self.check(resp, data); return data
    }

    @discardableResult
    func delete(_ path: String) async throws -> Data {
        let (data, resp) = try await URLSession.shared.data(for: request(path, method: "DELETE"))
        try Self.check(resp, data); return data
    }

    static func check(_ resp: URLResponse, _ data: Data) throws {
        let code = (resp as? HTTPURLResponse)?.statusCode ?? -1
        if code == 401 { throw Unauthorized() }          // dispara el auto-refresh
        guard (200..<300).contains(code) else {
            throw NSError(domain: "API", code: code,
                          userInfo: [NSLocalizedDescriptionKey: String(data: data, encoding: .utf8) ?? "error"])
        }
    }
}
