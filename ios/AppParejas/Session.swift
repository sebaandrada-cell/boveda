// Session.swift — Estado de la app: la cuenta, los grupos, las claves del grupo abierto y las fotos que se suben.
//
// Casi todo son esperas de red. Mientras se espera, la persona puede cambiar de grupo o cerrar la sesión: `visit` cambia
// cada vez que se abre o se cierra un grupo, y lo que vuelve de una visita anterior se descarta.

import SwiftUI
import PhotosUI
import CryptoKit

/// Clave del grupo abierto y su versión, que cambia cuando alguien sale. Solo está en memoria.
struct GroupKey { let dek: SymmetricKey; let version: Int }

/// Una foto para subir. Las de la cámara solo están en memoria.
enum Photo: Equatable {
    case picked(PhotosPickerItem)
    case camera(UUID, Data)

    /// Reducida y sin metadatos; nil si no se puede abrir.
    func jpeg() async -> Data? {
        let raw: Data?
        switch self {
        case .picked(let item): raw = try? await item.loadTransferable(type: Data.self)
        case .camera(_, let data): raw = data
        }
        guard let raw else { return nil }
        return await inBackground { ImageUtil.normalizeJPEG(raw) }
    }
}

/// Cifrar y reducir fotos, fuera del hilo de la pantalla.
func inBackground<T>(_ work: @escaping () -> T) async -> T { await Task.detached(priority: .userInitiated) { work() }.value }

@MainActor @Observable
final class Session {
    // MARK: Estado de la cuenta
    private(set) var loggedIn = false
    private(set) var locks = 0                 // cuántas veces se ha bloqueado: cada una rehace la pantalla del grupo
    var unlocked = true                       // al reabrir la app con sesión se pide Face ID
    private(set) var termsOk = false
    private(set) var needsRecovery = false    // este teléfono no tiene la clave de la cuenta
    private(set) var recoveryCode: String?    // código creado que la persona aún no dijo haber guardado
    private(set) var recoverySnoozed = false
    var pendingVerifyEmail: String?
    var pendingResetEmail: String?
    var error: String?
    var info: String?

    // MARK: Grupos
    private(set) var vaults: [VaultSummary] = []
    private(set) var currentVaultId: String?
    private(set) var vault: VaultInfo?
    private(set) var items: [Item] = []
    private(set) var alerts: [ScreenshotAlert] = []
    private(set) var members: [MemberName] = []
    private(set) var events: [GroupEvent] = []
    private(set) var myName: String?
    private(set) var myUserId: String?
    private(set) var waitingForKey = false
    /// Integrantes que esperan la clave. Nunca se les da sola: alguien la aprueba a mano, porque un servidor comprometido
    /// (o un código adivinado) podría colar a otra persona.
    private(set) var pendingMembers: [String] = []
    /// Integrantes cuya clave pública no es la que este teléfono recordaba: no se les sella nada.
    private(set) var keyChanged: [String] = []
    private(set) var keyHolders = KeyHolders.others
    /// Anulado el código y a la espera del nuevo: la hoja sigue abierta.
    private(set) var renewingInvite = false
    var blocked: [MemberName]?                // lista abierta de personas bloqueadas (nil = cerrada)
    var joinCode = ""
    private(set) var joining = false
    var inviteCode: String?
    var inviteError: String?
    private(set) var inviteExpiresAt: Double?
    var notice: String?
    var graceEnabled = UserDefaults.standard.object(forKey: "grace") as? Bool ?? true {
        didSet { UserDefaults.standard.set(graceEnabled, forKey: "grace") }
    }
    private(set) var sending: Sending<Photo>?
    // Avisos sin contenido (ver News.swift). Lo elegido sobrevive a una sesión caducada; lo demás es de la sesión.
    private(set) var newsOn = UserDefaults.standard.bool(forKey: "news_on") { didSet { UserDefaults.standard.set(newsOn, forKey: "news_on") } }
    /// Lo último visto en cada grupo, para marcar los que tienen algo nuevo.
    private(set) var newsSeen = UserDefaults.standard.dictionary(forKey: "news_seen") as? [String: Double] ?? [:]

    // MARK: Lo que no se enseña
    @ObservationIgnored private var access: String?
    @ObservationIgnored private var refreshToken: String?
    @ObservationIgnored private var tokensLoaded = false
    @ObservationIgnored private var tokensUnsaved = false
    @ObservationIgnored private var renewing: Task<Bool, Never>?
    @ObservationIgnored private var queue: Task<Void, Never>?
    @ObservationIgnored private var identityChecked = false
    @ObservationIgnored private var wrappedPrivateKey: String?
    @ObservationIgnored private var visit = 0
    @ObservationIgnored private var newsReady = false      // la llave y la tarea, comprobadas desde que se abrió la app
    @ObservationIgnored private var key: GroupKey?
    @ObservationIgnored private var olderKeys: [Int: SymmetricKey] = [:]
    @ObservationIgnored private var uploadTask: Task<Void, Never>?
    @ObservationIgnored private var leftAt: ContinuousClock.Instant?
    @ObservationIgnored private let photos = NSCache<NSString, NSData>()
    @ObservationIgnored private let thumbs = NSCache<NSString, UIImage>()

    var graceSeconds: Int { graceEnabled ? 60 : 0 }

    init() {
        photos.totalCostLimit = 32 << 20
        thumbs.totalCostLimit = 24 << 20
        loadTokens()
    }

    // MARK: - Tokens
    /// Lee la sesión guardada. Si iOS abre la app con el teléfono bloqueado no se puede leer: se intenta otra vez al volver.
    private func loadTokens() {
        guard !tokensLoaded, let a = try? Keychain.read(.access), let r = try? Keychain.read(.refresh) else { return }
        tokensLoaded = true
        access = a; refreshToken = r
        termsOk = UserDefaults.standard.string(forKey: "terms") == Terms.version
        unlocked = false; loggedIn = true
    }
    private func setTokens(_ t: Tokens) {
        tokensLoaded = true
        access = t.token; refreshToken = t.refreshToken
        saveTokens()
    }
    private func saveTokens() {
        do { try Keychain.write(access, .access); try Keychain.write(refreshToken, .refresh); tokensUnsaved = false }
        catch { tokensUnsaved = true }        // teléfono bloqueado: se guardan al volver
    }
    /// Olvida la sesión. La clave de la cuenta se queda en el teléfono, para poder volver a entrar.
    private func clearTokens() {
        access = nil; refreshToken = nil; saveTokens()
        try? Keychain.write(nil, .news); NewsAlerts.cancel(); newsReady = false; newsSeen = [:]
        for k in ["terms", "news_told", "news_seen", "news_since"] { UserDefaults.standard.removeObject(forKey: k) }
    }

    // MARK: - Servidor
    /// Llama con la sesión abierta. Si el servidor dice que caducó, la renueva y repite una vez.
    private func send(_ method: String, _ path: String, json: [String: Any]? = nil, blob: Data? = nil, keyVersion: Int? = nil) async throws -> (code: Int, data: Data) {
        let used = access
        let r = try await API(token: used).send(method, path, json: json, blob: blob, keyVersion: keyVersion)
        guard r.code == 401, used != nil, await renew(after: used) else { return r }
        return try await API(token: access).send(method, path, json: json, blob: blob, keyVersion: keyVersion)
    }
    /// De una en una: cada renovación gasta el refresh token, y dos a la vez con el mismo cerrarían la sesión.
    private func renew(after used: String?) async -> Bool {
        if let access, access != used { return true }
        if let renewing { return await renewing.value }
        let t = Task { let ok = await self.renewNow(); self.renewing = nil; return ok }
        renewing = t
        return await t.value
    }
    private func renewNow() async -> Bool {
        guard let used = refreshToken else { return false }
        let time = BackgroundTime(); defer { time.end() }     // a medias, el token quedaría gastado sin recibir el nuevo
        guard let r = try? await API().send("POST", "/auth/refresh", json: ["refreshToken": used]), refreshToken == used else { return false }
        if r.code == 400 || r.code == 401 { clearTokens(); return false }   // un corte o un fallo del servidor no cierran la sesión
        guard (200..<300).contains(r.code), let t = try? JSONDecoder().decode(Tokens.self, from: r.data) else { return false }
        setTokens(t)
        return true
    }

    private func get<T: Decodable>(_ path: String) async throws -> T {
        try JSONDecoder().decode(T.self, from: API.check(await send("GET", path)))
    }
    @discardableResult
    private func post(_ path: String, _ json: [String: Any] = [:]) async throws -> Data { try API.check(await send("POST", path, json: json)) }
    private func delete(_ path: String) async throws { try API.check(await send("DELETE", path)) }
    private func inVault(_ path: String, _ vid: String) -> String { path + (path.contains("?") ? "&" : "?") + "vaultId=" + vid }

    /// Tras un fallo: si el servidor ya no acepta la sesión (caducó o se cambió la contraseña), vuelve a la entrada.
    private func checkSession() {
        guard loggedIn, access == nil else { return }
        reset()
        error = s("session_closed")
    }

    /// Olvida en memoria todo lo de la cuenta que estaba abierta.
    private func reset() {
        dropSending(); closeGroup()
        loggedIn = false; unlocked = true; termsOk = false
        needsRecovery = false; recoveryCode = nil; recoverySnoozed = false; wrappedPrivateKey = nil; identityChecked = false
        vaults = []; myUserId = nil; myName = nil; blocked = nil; joinCode = ""; notice = nil
        error = nil; info = nil
    }

    // MARK: - Al salir y al volver
    func onBackground() {
        if leftAt == nil { leftAt = .now }
        if loggedIn, newsOn { NewsAlerts.schedule() }
        #if DEBUG
        // El simulador no lanza tareas en segundo plano. La prueba pide que se mire al salir (ver RecorridoTests).
        if UserDefaults.standard.bool(forKey: "mirar_al_salir") {
            Task {
                let time = BackgroundTime(); defer { time.end() }
                for _ in 0..<12 { try? await Task.sleep(for: .seconds(2)); if await NewsAlerts.check() { return } }
            }
        }
        #endif
    }
    func onForeground() {
        if !tokensLoaded { loadTokens() }
        if tokensUnsaved { saveTokens() }
        if loggedIn, Relock.needed(away: leftAt.map { ContinuousClock.now - $0 }) { unlocked = false; locks += 1 }
        leftAt = nil
        if recoverySnoozed { recoverySnoozed = snoozeActive }
    }

    // MARK: - Entrar
    func register(name: String, email: String, password: String, birthDate: String) async {
        error = nil; info = nil
        do {
            // La clave privada no se sube envuelta con la contraseña: solo con el código de recuperación.
            try await API.open("/auth/register", ["email": email, "password": password, "birthDate": birthDate,
                                                  "publicKey": E2EE.myPublicKeyB64(), "name": Names.clean(name)])
            pendingVerifyEmail = email
        } catch let e as HTTPError {
            let known = [("email_taken", "reg_err_email_taken"), ("weak_password", "reg_err_weak"), ("underage", "reg_err_underage"),
                         ("birth_date", "reg_err_birth"), ("email_send_failed", "reg_err_email_send")].first { e.body.contains($0.0) }
            error = known.map { s($0.1) } ?? s("reg_err_generic", networkMessage(e))
        } catch { self.error = s("reg_err_generic", networkMessage(error)) }
    }

    func verifyEmail(_ code: String) async {
        guard let email = pendingVerifyEmail else { return }
        info = nil
        do { try enter(await API.open("/auth/verify", ["email": email, "code": code])) }
        catch is HTTPError { error = s("err_code_invalid") }
        catch { self.error = networkMessage(error) }
    }
    func resendVerify() async {
        guard let email = pendingVerifyEmail else { return }
        do { try await API.open("/auth/resend", ["email": email]); error = nil; info = s("code_resent") }
        catch { info = nil; self.error = networkMessage(error) }
    }

    func login(email: String, password: String) async {
        error = nil; info = nil
        do { try enter(await API.open("/auth/login", ["email": email, "password": password])) }
        catch let e as HTTPError {
            if e.body.contains("email_not_verified") {
                _ = try? await API.open("/auth/resend", ["email": email])
                pendingVerifyEmail = email; error = s("login_err_unverified")
            } else if e.body.contains("invalid_credentials") { error = s("login_err_credentials") }
            else if e.body.contains("account_suspended") { error = s("account_suspended") }
            else { error = s("login_err_generic", networkMessage(e)) }
        } catch { self.error = s("login_err_generic", networkMessage(error)) }
    }

    private func enter(_ data: Data) throws {
        let t = try JSONDecoder().decode(Tokens.self, from: data)
        setTokens(t)
        myUserId = t.userId
        termsOk = UserDefaults.standard.string(forKey: "terms") == Terms.version
        pendingVerifyEmail = nil; error = nil; info = nil
        unlocked = true; loggedIn = true
    }

    func requestPasswordReset(_ email: String) async {
        error = nil; info = nil
        do { try await API.open("/auth/password/reset-request", ["email": email]); pendingResetEmail = email }
        catch { self.error = networkMessage(error) }
    }
    func confirmPasswordReset(code: String, newPassword: String) async {
        guard let email = pendingResetEmail else { return }
        do {
            try await API.open("/auth/password/reset-confirm", ["email": email, "code": code, "newPassword": newPassword])
            pendingResetEmail = nil; error = nil; info = s("password_changed")
        } catch is HTTPError { error = s("err_reset_code") } catch { self.error = networkMessage(error) }
    }
    /// Volver atrás desde «Verifica tu correo» o «Restablece tu contraseña».
    func cancelCode() { pendingVerifyEmail = nil; pendingResetEmail = nil; error = nil; info = nil }

    func acceptTerms() async {
        error = nil
        do { try await post("/me/terms", ["version": Terms.version]) }
        catch let e as HTTPError where e.code == 404 {}       // el servidor aún no tiene la ruta
        catch { self.error = networkMessage(error); checkSession(); return }
        UserDefaults.standard.set(Terms.version, forKey: "terms"); termsOk = true
    }

    func logout() async {
        let old = refreshToken, news = try? Keychain.read(.news)
        newsOn = false; clearTokens(); reset()
        if let old { _ = try? await API.open("/auth/logout", ["refreshToken": old, "newsToken": news ?? ""]) }
    }
    func deleteAccount() async {
        error = nil
        do { try await post("/auth/delete-account") } catch { self.error = s("delete_failed"); checkSession(); return }
        try? Keychain.write(nil, .pendingRecovery)
        newsOn = false; clearTokens(); reset()
    }

    // MARK: - Clave de la cuenta y código de recuperación
    /// Compara la clave de este teléfono con la de la cuenta. Si la app se cerró a medias, vuelve a pedir o a enseñar el
    /// código. Solo corre dentro de la cola de `refresh`: dos a la vez crearían dos códigos y solo valdría uno.
    private func syncIdentity() async throws {
        guard !identityChecked else { return }
        let rec: Recovery = try await get("/auth/recovery")
        let mine = try E2EE.myPublicKeyB64()
        guard loggedIn else { return }
        wrappedPrivateKey = rec.wrappedPrivateKey
        if let theirs = rec.publicKey, theirs != mine { needsRecovery = true; identityChecked = true; return }
        let pending = try Keychain.read(.pendingRecovery).flatMap { Data(base64Encoded: $0) }
        let opens = pending.map { p in rec.wrappedPrivateKey.map { E2EE.opensRecovery($0, secret: p) } ?? false } ?? false
        switch RecoveryStep.next(onServer: rec.wrappedPrivateKey != nil, pendingOpens: opens) {
        case .create: try await createRecoveryCode()
        case .showPending: recoverySnoozed = snoozeActive; recoveryCode = E2EE.recoveryText(pending!)
        case .nothing: break
        }
        identityChecked = true
    }

    /// Crea un código, lo guarda en el teléfono y sube la copia. Solo se enseña si el servidor la aceptó.
    private func createRecoveryCode() async throws {
        let secret = E2EE.newRecoverySecret()
        try Keychain.write(secret.base64EncodedString(), .pendingRecovery)
        let wrapped = try E2EE.wrapPrivateKey(with: secret)
        try await post("/auth/recovery", ["wrappedPrivateKey": wrapped])
        guard loggedIn else { return }
        wrappedPrivateKey = wrapped
        showRecoveryCode(); recoveryCode = E2EE.recoveryText(secret)
    }
    /// Código nuevo para quien perdió el suyo y aún tiene este teléfono. El anterior deja de valer.
    func renewRecoveryCode() async {
        error = nil
        await queued {
            guard self.loggedIn, !self.needsRecovery else { return }
            do { try await self.createRecoveryCode() } catch { self.error = s("recovery_new_failed"); self.checkSession() }
        }
    }
    func recoverySaved() { try? Keychain.write(nil, .pendingRecovery); showRecoveryCode(); recoveryCode = nil }
    private var snoozeActive: Bool {
        RecoverySnooze.active(until: UserDefaults.standard.double(forKey: "recovery_snoozed_until"), now: Date().timeIntervalSince1970)
    }
    /// «Recordármelo mañana»: el código sigue en el teléfono y los grupos avisan de que falta guardarlo.
    func snoozeRecovery() {
        UserDefaults.standard.set(Date().timeIntervalSince1970 + RecoverySnooze.seconds, forKey: "recovery_snoozed_until")
        recoverySnoozed = true
    }
    func showRecoveryCode() { UserDefaults.standard.removeObject(forKey: "recovery_snoozed_until"); recoverySnoozed = false }

    func restore(_ code: String) async {
        error = nil
        guard let secret = E2EE.recoverySecret(from: code) else { error = s("err_recovery_invalid"); return }
        if wrappedPrivateKey == nil {
            do { let r: Recovery = try await get("/auth/recovery"); wrappedPrivateKey = r.wrappedPrivateKey }
            catch { self.error = networkMessage(error); checkSession(); return }
        }
        guard let wrapped = wrappedPrivateKey else { error = s("err_recovery_missing"); return }
        do { try E2EE.restorePrivateKey(wrappedB64: wrapped, secret: secret) } catch { self.error = s("err_recovery_mismatch"); return }
        needsRecovery = false
        await refresh()
    }

    // MARK: - Ponerse al día
    /// Uno detrás de otro, y sin que cerrar una pantalla los corte a medias.
    private func queued(_ work: @escaping @MainActor () async -> Void) async {
        while let queue { await queue.value }
        let t = Task { await work(); self.queue = nil }
        queue = t
        await t.value
    }
    func refresh() async { await queued { await self.refreshNow() } }
    /// Mientras se vea la pantalla que lo pide. Si iOS abre la app en segundo plano no se toca la sesión (ver News.swift).
    func keepFresh(every wait: Duration) async {
        while !Task.isCancelled {
            let on = NewsAlerts.visible
            if on { await refresh() }
            try? await Task.sleep(for: on ? wait : .milliseconds(300))
        }
    }

    private func refreshNow() async {
        guard loggedIn, !needsRecovery else { return }
        do {
            try await syncIdentity()
            guard loggedIn, !needsRecovery else { return }
            let v = visit
            let list: VaultsResponse = try await get("/vaults")
            guard loggedIn else { return }
            vaults = list.vaults
            await noteNews()
            guard v == visit, let vid = currentVaultId else { return }
            guard vaults.contains(where: { $0.id == vid }) else { closeGroup(); return }
            let r: VaultResponse = try await get(inVault("/vault", vid))
            guard v == visit else { return }
            guard let info = r.vault, info.status != "destroyed" else { closeGroup(); return }
            vault = info; items = r.items ?? []; alerts = r.alerts ?? []; members = r.memberNames ?? []
            events = (r.events ?? []) + (r.joins ?? []); myName = r.myName; myUserId = r.me ?? myUserId
            try await syncKeys(vid, info, v)
        } catch { checkSession() }           // sin conexión: se reintenta en la próxima vuelta
    }

    func openGroup(_ id: String) async { show(id); await refresh() }
    func closeGroup() { show(nil) }
    private func show(_ id: String?, key: GroupKey? = nil) {
        visit += 1
        currentVaultId = id; self.key = key; olderKeys = [:]
        photos.removeAllObjects(); thumbs.removeAllObjects()
        vault = nil; items = []; alerts = []; members = []; events = []; pendingMembers = []; keyChanged = []; waitingForKey = false
        inviteCode = nil; inviteError = nil; error = nil
    }

    // MARK: - Avisos
    private func noteNews() async {
        if NewsAlerts.visible {                // una subida sigue con la app en segundo plano: eso no es haberlo visto
            let seen = News.seen(newsSeen, vaults, open: currentVaultId)
            if seen != newsSeen { newsSeen = seen; UserDefaults.standard.set(seen, forKey: "news_seen") }
            let latest = vaults.compactMap(\.latestAt).max() ?? 0
            if latest > UserDefaults.standard.double(forKey: "news_told") { UserDefaults.standard.set(latest, forKey: "news_told") }
        }
        if newsOn, !newsReady { try? await startNews() }
    }
    private func startNews() async throws {
        struct Key: Decodable { let token: String }
        let old = try Keychain.read(.news), now = Date().timeIntervalSince1970
        if News.renew(old, since: UserDefaults.standard.double(forKey: "news_since"), now: now) {
            let new = try JSONDecoder().decode(Key.self, from: await post("/me/news-token", old.map { ["old": $0] } ?? [:])).token
            guard loggedIn else { throw CancellationError() }
            try Keychain.write(new, .news); UserDefaults.standard.set(now, forKey: "news_since")
        }
        newsReady = true
        NewsAlerts.schedule()
    }
    /// Activa los avisos en este iPhone. El permiso para avisar ya tiene que estar dado.
    func enableNews() async {
        error = nil
        do { try await startNews(); newsOn = true } catch { self.error = s("news_failed"); checkSession() }
    }
    func disableNews() async {
        let old = try? Keychain.read(.news)
        newsOn = false; newsReady = false
        try? Keychain.write(nil, .news); NewsAlerts.cancel()
        if let old { _ = try? await API.open("/news/off", ["token": old]) }
    }

    // MARK: - Clave del grupo
    private func syncKeys(_ vid: String, _ info: VaultInfo, _ v: Int) async throws {
        // Alguien salió y se cambió la clave: la que hay en memoria ya no es la vigente.
        if let key, key.version != info.keyVersion ?? 0 { forgetKeys() }
        if key == nil {
            let mine: MyKey = try await get(inVault("/vault/key", vid))
            guard v == visit else { return }
            if let w = mine.wrappedDek, let dek = try? E2EE.open(sealedB64: w) { key = GroupKey(dek: dek, version: mine.keyVersion ?? 0) }
        }
        waitingForKey = key == nil
        if key == nil { pendingMembers = []; keyChanged = [] }
        var all: MembersResponse = try await get(inVault("/vault/members", vid))
        guard v == visit else { return }
        keyHolders = KeyHolders.of(me: myUserId, members: all.members)
        guard let key else { return }
        _ = checkPins(all.members)
        // Tengo la clave pero el servidor no guarda mi copia (falló al crear el grupo o al entrar): sin ella, al cerrar el
        // grupo perdería sus fotos.
        if let mine = all.members.first(where: { $0.userId == myUserId }), !mine.hasKey {
            _ = try? await giveKey(key, to: mine.userId, E2EE.myPublicKeyB64(), vid)
            guard v == visit else { return }
        }
        // Alguien salió: cambiar la clave antes de nada, para no cifrar lo nuevo con una que esa persona tiene.
        if info.rekeyNeeded == true {
            try await rotate(from: key, all.members, vid, v)
            guard v == visit else { return }
            all = try await get(inVault("/vault/members", vid))
            guard v == visit else { return }
            _ = checkPins(all.members)
        }
        pendingMembers = KeyShare.pending(me: myUserId, members: all.members).filter { !keyChanged.contains($0) }
        keyHolders = KeyHolders.of(me: myUserId, members: all.members)
    }
    private func forgetKeys() { key = nil; olderKeys = [:]; keyChanged = []; keyHolders = .others }

    /// Compara las claves públicas que da el servidor con las que este teléfono recordaba, y recuerda las nuevas. Devuelve a
    /// quién le ha cambiado; a esas personas no se les sella nada. Si lo recordado no se puede leer, no se sella a nadie.
    private func checkPins(_ members: [Member]) -> [String] {
        let raw: String?
        do { raw = try Keychain.read(.keyPins) } catch { keyChanged = members.map(\.userId).filter { $0 != myUserId }; return keyChanged }
        let pins = raw.flatMap { try? JSONDecoder().decode([String: String].self, from: Data($0.utf8)) } ?? [:]
        var changed = KeyPins.changed(pins, members: members, me: myUserId)
        let learnt = KeyPins.learn(pins, members: members, me: myUserId)
        if learnt.count != pins.count {
            // Si no se pudo guardar, a los recién vistos no se les sella nada todavía.
            let saved = (try? JSONEncoder().encode(learnt)).flatMap { String(data: $0, encoding: .utf8) }.map { (try? Keychain.write($0, .keyPins)) != nil } ?? false
            if !saved { changed += learnt.keys.filter { pins[$0] == nil } }
        }
        keyChanged = changed
        return changed
    }

    private func giveKey(_ key: GroupKey, to userId: String, _ publicKey: String, _ vid: String) async throws {
        try await post(inVault("/vault/keys", vid), ["forUserId": userId, "wrappedDek": E2EE.seal(dek: key.dek, toPublicKeyB64: publicKey), "keyVersion": key.version])
    }

    /// Crea una clave nueva, la sella para quien tenía la anterior y sube la anterior cifrada con la nueva. Si otro teléfono
    /// lo hizo antes (409), olvida la suya y la pide en la próxima vuelta.
    private func rotate(from old: GroupKey, _ all: [Member], _ vid: String, _ v: Int) async throws {
        guard let to = KeyRotation.recipients(me: myUserId, members: all) else { return }
        // Con la clave de alguien cambiada no se rota: la clave nueva acabaría sellada para quien no debe.
        let changed = checkPins(all)
        guard !to.contains(where: { changed.contains($0.userId) }) else { return }
        let new = GroupKey(dek: E2EE.newDEK(), version: old.version + 1), mine = try E2EE.myPublicKeyB64()
        let keys = try to.map { ["userId": $0.userId, "wrappedDek": try E2EE.seal(dek: new.dek, toPublicKeyB64: $0.userId == myUserId ? mine : $0.publicKey!)] }
        let r = try await send("POST", inVault("/vault/rotate", vid), json: ["fromVersion": old.version, "keys": keys,
                                                                            "prevWrapped": E2EE.wrapPrevKey(old.dek, with: new.dek)])
        guard v == visit else { return }
        if r.code == 200 {
            olderKeys[old.version] = old.dek
            key = new
            vault?.keyVersion = new.version; vault?.rekeyNeeded = false
            inviteCode = nil                 // el servidor anuló el código: llevaba la clave anterior
        } else if r.code == 409 { forgetKeys() }
    }

    /// Clave de una versión: la vigente, una ya calculada o bajando por la cadena de claves.
    private func dek(for version: Int, _ vid: String) async -> SymmetricKey? {
        guard let now = key else { return nil }
        if version == now.version { return now.dek }
        if let k = olderKeys[version] { return k }
        let v = visit
        guard let r: KeyChain = try? await get(inVault("/vault/key/chain", vid)), v == visit else { return nil }
        let chain = Dictionary(r.chain.map { ($0.version, $0.wrappedPrev) }) { a, _ in a }
        guard let k = try? KeyRotation.walk(to: version, from: now.version, dek: now.dek, chain: chain) else { return nil }
        if key?.version == now.version { olderKeys[version] = k }
        return k
    }

    /// Da la clave a UN integrante, solo cuando alguien del grupo lo aprueba a mano.
    func grantKey(_ userId: String) async {
        guard let vid = currentVaultId, let key else { return }
        do {
            let all: MembersResponse = try await get(inVault("/vault/members", vid))
            if let m = all.members.first(where: { $0.userId == userId && !$0.hasKey }), let pub = m.publicKey {
                if checkPins(all.members).contains(userId) { self.error = s("key_grant_failed") } else { try await giveKey(key, to: userId, pub, vid) }
            }
        } catch { self.error = s("key_grant_failed") }
        await refresh()
    }

    // MARK: - Crear, entrar e invitar
    func createGroup(_ name: String) async {
        struct Created: Decodable { let vaultId: String }
        error = nil
        do {
            let vid = try JSONDecoder().decode(Created.self, from: await post("/vaults", ["name": name])).vaultId
            let new = GroupKey(dek: E2EE.newDEK(), version: 0)
            do {
                if myUserId == nil { let r: VaultResponse = try await get(inVault("/vault", vid)); myUserId = r.me }
                guard let me = myUserId else { throw E2EE.Failure.badFormat }
                try await giveKey(new, to: me, E2EE.myPublicKeyB64(), vid)
            } catch {
                // Sin la clave guardada, las fotos del grupo se perderían al cerrarlo: no se deja a medias.
                _ = try? await post("/vaults/\(vid)/leave", ["deletePhotos": true])
                throw error
            }
            show(vid, key: new)
            await refresh()
        } catch { self.error = s("err_create_group", networkMessage(error)); checkSession() }
    }

    /// Entrar con lo escrito. Si no se puede, se queda ahí para corregirlo o reintentar.
    func join() async {
        guard !joining else { return }
        joining = true; defer { joining = false }
        error = nil
        let raw = InviteKey.find(joinCode) ?? joinCode
        guard let parsed = InviteKey.parse(raw) else { error = s("join_err_incomplete"); return }
        let r = try? await send("GET", "/pair/invite-key/" + parsed.id)
        let blob = r.flatMap { try? JSONDecoder().decode(InviteKeyBlob.self, from: $0.data).inviteKey }
        switch InviteKey.plan(raw, http: r?.code ?? -1, blob: blob) {
        case .badFormat: error = s("join_err_incomplete")
        case .unknownCode: error = s("join_err_unknown")
        case .wrongSecret: error = s("join_err_secret")
        case .network: error = s("join_err_network")
        case .legacy(let id): await accept(id, nil, nil)
        case .withKey(let id, let dek): await accept(id, dek, parsed.secret.map { InviteKey.joinProof(secret: $0, id: id) })
        }
        checkSession()
    }

    private func accept(_ id: String, _ dek: SymmetricKey?, _ proof: String?) async {
        struct Accepted: Decodable { let vaultId: String }
        do {
            var body: [String: Any] = ["code": id]
            if let proof { body["proof"] = proof }
            let vid = try JSONDecoder().decode(Accepted.self, from: await post("/pair/accept", body)).vaultId
            var mine: GroupKey?
            if let dek {
                // Con la clave en la mano me la guardo yo mismo: nadie más tiene que abrir la app. Si falla, lo repite syncKeys.
                let now: MyKey? = try? await get(inVault("/vault/key", vid))
                let k = GroupKey(dek: dek, version: now?.keyVersion ?? 0)
                mine = k
                if let me = myUserId {
                    do { try await giveKey(k, to: me, E2EE.myPublicKeyB64(), vid) }
                    catch let e as HTTPError where e.code == 409 { mine = nil }   // la clave cambió entretanto
                    catch {}
                }
            }
            guard loggedIn else { return }
            joinCode = ""
            show(vid, key: mine)
            await refresh()
        } catch { self.error = s(error is HTTPError ? "join_err_rejected" : "join_err_network") }
    }

    func showInviteCode() async { inviteCode = await fetchInviteCode() }

    /// Código completo del grupo abierto: el corto y el secreto que abre la clave. Si no se puede, nil y el motivo en `inviteError`.
    func fetchInviteCode() async -> String? {
        guard let vid = currentVaultId else { return nil }
        let v = visit
        let r = try? await send("GET", "/vaults/\(vid)/invite")
        let invite = r.flatMap { try? JSONDecoder().decode(InviteCode.self, from: $0.data) }
        guard v == visit else { return nil }
        inviteError = (InviteError(http: r?.code ?? -1) ?? (invite == nil ? .network : nil))?.text
        guard inviteError == nil, let invite else { return nil }
        inviteExpiresAt = invite.expiresAt
        guard let key else { return invite.inviteCode }       // sin clave todavía: el código corto
        let secret = InviteKey.secret(for: key.dek, id: invite.inviteCode)
        do {
            try await post("/vaults/\(vid)/invite/key", ["code": invite.inviteCode, "wrappedKey": InviteKey.wrap(key.dek, secret: secret, id: invite.inviteCode), "keyVersion": key.version,
                                                           "joinHash": InviteKey.joinHash(InviteKey.joinProof(secret: secret, id: invite.inviteCode))])
        } catch {
            // Sin la clave en el servidor el código largo no abre nada: mejor decirlo que mandar una invitación que no sirve.
            if v == visit { inviteError = s("invite_err_network") }
            return nil
        }
        return v == visit ? InviteKey.fullCode(id: invite.inviteCode, secret: secret) : nil
    }

    /// Anula el código (deja de valer al momento) y enseña uno nuevo.
    func revokeInvite() async {
        guard let vid = currentVaultId, !renewingInvite else { return }
        renewingInvite = true; defer { renewingInvite = false }
        do { try await delete("/vaults/\(vid)/invite?rotate=1") } catch { inviteError = s("invite_revoke_failed"); return }
        inviteCode = nil
        await refresh()                      // cambia la clave del grupo antes de pedir el código nuevo: el anterior la llevaba
        guard vid == currentVaultId else { return }
        inviteCode = await fetchInviteCode()
        notice = s("invite_revoked")
    }

    // MARK: - Integrantes
    /// Hace algo en el grupo abierto y después se pone al día. Devuelve si salió bien.
    @discardableResult
    private func act(done: String? = nil, failed: String? = nil, _ work: (String) async throws -> Void) async -> Bool {
        guard let vid = currentVaultId else { return false }
        error = nil
        var ok = true
        do { try await work(vid) } catch { ok = false }
        if vid == currentVaultId {
            if ok, let done { notice = done }
            if !ok, let failed { error = failed }
        }
        await refresh()
        return ok
    }

    func saveName(_ raw: String) async {
        let name = Names.clean(raw)
        guard !name.isEmpty else { return }
        await act { _ in try await self.post("/me/name", ["name": name]); self.myName = name }
    }
    /// Saca a otro integrante. Después este teléfono cambia la clave del grupo (ver syncKeys).
    func removeMember(_ userId: String) async {
        await act(done: s("member_removed"), failed: s("member_remove_failed")) { vid in
            try await self.post("/vaults/\(vid)/members/\(userId)/remove"); self.inviteCode = nil
        }
    }
    func blockMember(_ userId: String) async {
        await act(done: s("block_done"), failed: s("block_failed")) { vid in
            try await self.post("/vaults/\(vid)/members/\(userId)/block"); self.inviteCode = nil
        }
    }
    /// Denuncia una foto o a un integrante. La foto no se manda. Devuelve si llegó.
    func report(itemId: String?, userId: String, reason: ReportReason, details: String) async -> Bool {
        guard let vid = currentVaultId else { return false }
        var json: [String: Any] = ["userId": userId, "reason": reason.rawValue, "details": details.trimmingCharacters(in: .whitespacesAndNewlines)]
        if let itemId { json["itemId"] = itemId }
        guard (try? await post("/vaults/\(vid)/report", json)) != nil else { return false }
        notice = s("report_sent")
        return true
    }
    func showBlocked() async {
        do { let r: Blocks = try await get("/me/blocks"); error = nil; blocked = r.blocks } catch { self.error = s("blocked_failed"); checkSession() }
    }
    func unblock(_ userId: String) async {
        do { try await delete("/me/blocks/\(userId)"); blocked?.removeAll { $0.userId == userId } }
        catch { blocked = nil; self.error = s("blocked_failed"); checkSession() }
    }
    /// Salir del grupo, borrando o dejando mis fotos. Si era la última persona, el grupo se borra.
    func leaveGroup(deletePhotos: Bool) async {
        guard let vid = currentVaultId else { return }
        do { try await post("/vaults/\(vid)/leave", ["deletePhotos": deletePhotos]) } catch { self.error = s("leave_failed"); return }
        if sending?.group == vid { dropSending() }
        if vid == currentVaultId { closeGroup() }
        await refresh()
    }

    // MARK: - Subir fotos
    /// Sube fotos al grupo abierto; sigue aunque se cambie de pantalla. Si quedaban otras sin subir en él, van delante.
    func send(_ photos: [Photo]) {
        guard let vid = currentVaultId, !photos.isEmpty, sending?.running != true else { return }
        if sending?.group != vid { dropSending() }
        sending = (sending ?? Sending(group: vid, left: [])).resume(adding: photos)
        startUploads(vid)
    }
    func retryUploads() {
        guard let s = sending, !s.running else { return }
        sending = s.resume()
        startUploads(s.group)
    }
    func cancelUploads() { sending = sending?.cancel() }
    private func dropSending() { uploadTask?.cancel(); uploadTask = nil; sending = nil }

    private func startUploads(_ vid: String) {
        error = nil
        uploadTask = Task {
            let time = BackgroundTime(); defer { time.end() }
            var held: GroupKey?, last = UploadResult.ok
            while !Task.isCancelled, let now = sending, now.running {
                if let k = await groupKey(vid) { held = k }          // fuera del grupo se sigue con la que había al salir
                let jpeg = await now.left[0].jpeg()
                last = await upload(jpeg, held, vid)
                if last == .keyChanged, currentVaultId == vid, !Task.isCancelled {
                    forgetKeys(); await refresh()
                    held = await groupKey(vid)
                    last = await upload(jpeg, held, vid)
                }
                if Task.isCancelled { return }
                sending = sending?.after(last)
                if sending?.running != true { break }
                if currentVaultId == vid { await refresh() }
            }
            guard !Task.isCancelled, let end = sending else { return }
            // Se cierra la cola antes de volver a esperar: en cuanto no está en marcha se puede lanzar otra, y si esta siguiera
            // mirándola subirían las mismas fotos las dos.
            defer { if currentVaultId == vid { Task { await refresh() } } }
            guard end.left.isEmpty else { return }
            sending = nil
            if end.total == 1, end.skipped == 1 { error = s(last == .tooBig ? "upload_too_big" : "photo_err_process") }
            else if end.skipped > 0 { error = plural("upload_skipped", end.skipped) }
            else if end.sent > 1 { notice = plural("upload_done", end.sent) }
        }
    }

    /// La clave vigente del grupo abierto. Si alguien salió, antes la cambia.
    private func groupKey(_ vid: String) async -> GroupKey? {
        guard currentVaultId == vid else { return nil }
        if key == nil || vault?.rekeyNeeded == true { await refresh() }
        return currentVaultId == vid && vault?.rekeyNeeded != true ? key : nil
    }

    /// Cifra y sube una foto con su miniatura.
    private func upload(_ jpeg: Data?, _ key: GroupKey?, _ vid: String) async -> UploadResult {
        struct Created: Decodable { let itemId: String }
        guard let jpeg else { return .unreadable }
        guard let key else { return .keyChanged }
        guard let blob = await inBackground({ try? E2EE.encryptPhoto(jpeg, dek: key.dek) }),
              let r = try? await send("POST", inVault("/vault/items", vid), blob: blob, keyVersion: key.version) else { return .failed }
        let result = UploadResult(http: r.code, body: String(decoding: r.data, as: UTF8.self))
        // Si la miniatura no llega, la cuadrícula usa la foto entera: no es un fallo que enseñar.
        if result == .ok, let id = try? JSONDecoder().decode(Created.self, from: r.data).itemId,
           let mini = await inBackground({ ImageUtil.thumbnail(jpeg).flatMap { try? E2EE.encryptPhoto($0, dek: key.dek) } }) {
            _ = try? await send("POST", inVault("/vault/items/\(id)/thumb", vid), blob: mini, keyVersion: key.version)
        }
        return result
    }

    // MARK: - Ver y borrar fotos
    func confirm(_ id: String) async { await act { vid in try await self.post(self.inVault("/vault/items/\(id)/confirm", vid)) } }

    /// Descarga y descifra la foto entera.
    func content(_ item: Item) async -> Data? {
        if let d = photos.object(forKey: item.id as NSString) { return d as Data }
        guard let vid = currentVaultId, let dek = await dek(for: item.keyVersion ?? 0, vid) else { return nil }
        let v = visit
        guard let plain = await decrypted("/vault/items/\(item.id)/content", dek, vid) else { return nil }
        if v == visit { photos.setObject(plain as NSData, forKey: item.id as NSString, cost: plain.count) }
        return plain
    }
    private func decrypted(_ path: String, _ dek: SymmetricKey, _ vid: String) async -> Data? {
        guard let r = try? await send("GET", inVault(path, vid)), r.code == 200 else { return nil }
        return await inBackground { try? E2EE.decryptPhoto(r.data, dek: dek) }
    }

    func cachedThumb(_ id: String) -> UIImage? { thumbs.object(forKey: id as NSString) }
    /// La foto en pequeño para la cuadrícula. Las subidas con una app antigua no tienen miniatura: se reduce la entera.
    func thumb(_ item: Item) async -> UIImage? {
        if let t = cachedThumb(item.id) { return t }
        guard let vid = currentVaultId, let dek = await dek(for: item.keyVersion ?? 0, vid) else { return nil }
        let v = visit
        var data: Data?
        if item.hasThumb == true { data = await decrypted("/vault/items/\(item.id)/thumb", dek, vid) }
        if data == nil { data = await decrypted("/vault/items/\(item.id)/content", dek, vid) }
        guard let data, let image = await inBackground({ ImageUtil.grid(data) }), v == visit else { return nil }
        thumbs.setObject(image, forKey: item.id as NSString, cost: Int(image.size.width * image.size.height) * 4)
        return image
    }

    func deleteItem(_ id: String) async {
        let g = graceSeconds
        await act(done: g > 0 ? s("photo_delete_grace", g) : s("photo_deleted"), failed: s("photo_delete_failed")) { vid in
            try await self.delete(self.inVault("/vault/items/\(id)?graceSeconds=\(g)", vid))
        }
    }
    /// Borra todas las fotos pero conserva el grupo.
    func clearAll() async {
        let g = graceSeconds
        await act(done: g > 0 ? s("photos_delete_grace", g) : s("photos_deleted"), failed: s("photos_delete_failed")) { vid in
            try await self.post(self.inVault("/vault/clear", vid), ["graceSeconds": g])
        }
    }
    func undoDeletes() async { await act(done: s("deletion_cancelled")) { vid in try await self.post(self.inVault("/vault/clear/cancel", vid)) } }
    func destroy() async {
        let g = graceSeconds
        await act(failed: s("net_generic")) { vid in try await self.post(self.inVault("/vault/destroy", vid), ["graceSeconds": g]) }
    }
    func cancelDestroy() async { await act(failed: s("net_generic")) { vid in try await self.post(self.inVault("/vault/destroy/cancel", vid)) } }

    /// Avisa al grupo de una captura de pantalla con una foto destapada.
    func reportScreenshot() {
        guard let vid = currentVaultId else { return }
        Task { _ = try? await post(inVault("/vault/screenshot", vid)) }
    }
}

/// Tiempo extra que da iOS para acabar lo que está a medias cuando se sale de la app.
@MainActor
final class BackgroundTime {
    private var id = UIBackgroundTaskIdentifier.invalid
    init() { id = UIApplication.shared.beginBackgroundTask { [weak self] in MainActor.assumeIsolated { self?.end() } } }
    func end() {
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id); id = .invalid
    }
}
