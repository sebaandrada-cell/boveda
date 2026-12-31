// Logic.swift — Reglas de la app sin pantallas ni red, para poder probarlas. Son las mismas que en Android
// (Logic.kt e InviteKey.kt) y las pruebas usan los mismos casos.

import Foundation
import CryptoKit

// MARK: - Base32 de Crockford (código de recuperación e invitación)
enum Crockford {
    static let alphabet = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")   // sin I, L, O, U

    static func encode(_ data: Data) -> String {
        var out = "", acc = 0, bits = 0
        for b in data {
            acc = (acc << 8) | Int(b); bits += 8
            while bits >= 5 { out.append(alphabet[(acc >> (bits - 5)) & 31]); bits -= 5 }
            acc &= (1 << bits) - 1
        }
        if bits > 0 { out.append(alphabet[(acc << (5 - bits)) & 31]) }
        return out
    }

    /// nil si hay un carácter de otro alfabeto, no salen `size` bytes o sobran bits que no son cero.
    static func decode(_ text: String, size: Int) -> Data? {
        var out = Data(), acc = 0, bits = 0
        for c in text {
            guard let v = alphabet.firstIndex(of: c) else { return nil }
            acc = (acc << 5) | v; bits += 5
            if bits >= 8 { out.append(UInt8((acc >> (bits - 8)) & 0xFF)); bits -= 8; acc &= (1 << bits) - 1 }
        }
        return out.count == size && acc == 0 ? out : nil
    }

    /// Mayúsculas, sin espacios ni guiones, y los parecidos (O→0, I/L→1).
    static func normalize(_ raw: String) -> String {
        String(raw.uppercased().filter { !$0.isWhitespace && $0 != "-" }.map { (c: Character) -> Character in
            switch c { case "O": "0"; case "I", "L": "1"; default: c }
        })
    }
}

extension String {
    /// Trozos de `n` caracteres.
    func chunks(_ n: Int) -> [String] {
        let c = Array(self)
        return stride(from: 0, to: c.count, by: n).map { String(c[$0..<Swift.min($0 + n, c.count)]) }
    }
}

// MARK: - Invitación que lleva la clave del grupo
/// Código completo = id (8 caracteres, lo ve el servidor) + secreto (16 caracteres = 80 bits, nunca sale del móvil).
/// Quien invita envuelve la clave del grupo con el secreto y sube el resultado; quien entra la abre con el secreto.
/// El secreto se deriva de la clave del grupo, así que cualquier integrante enseña el mismo código.
enum InviteKey {
    static let idLength = 8
    private static let secretBytes = 10, secretChars = 16
    private static let page = "https://sebaandrada-cell.github.io/boveda-web/i/#"

    struct Parsed { let id: String; let secret: Data? }

    enum JoinPlan: Equatable {
        case badFormat, unknownCode, wrongSecret, network
        case legacy(id: String)
        case withKey(id: String, dek: SymmetricKey)
    }

    /// 8 caracteres = código corto, sin clave. 24 = id + secreto. Otra cosa no vale.
    static func parse(_ raw: String) -> Parsed? {
        let n = Crockford.normalize(raw)
        guard n.allSatisfy({ Crockford.alphabet.contains($0) }) else { return nil }
        if n.count == idLength { return Parsed(id: n, secret: nil) }
        guard n.count == idLength + secretChars, let secret = Crockford.decode(String(n.dropFirst(idLength)), size: secretBytes) else { return nil }
        return Parsed(id: String(n.prefix(idLength)), secret: secret)
    }

    // Seis grupos de cuatro, juntos o separados por un espacio o un guion. El «lookahead» deja que las coincidencias se
    // solapen: unas palabras de cuatro letras justo delante no tapan el código.
    private static let full = try! NSRegularExpression(
        pattern: "(?<![0-9A-Za-z])(?=((?:[0-9A-Za-z]{4}[\\s-]?){5}[0-9A-Za-z]{4})(?![0-9A-Za-z]))")

    /// El código completo que haya dentro de un texto: el mensaje entero, el enlace o el código suelto.
    static func find(_ raw: String) -> String? {
        full.matches(in: raw, range: NSRange(raw.startIndex..., in: raw)).lazy
            .compactMap { Range($0.range(at: 1), in: raw).map { Crockford.normalize(String(raw[$0])) } }
            .first { $0.prefix(idLength).allSatisfy { ("0"..."9").contains($0) || ("A"..."F").contains($0) } && parse($0)?.secret != nil }
    }

    /// Enlace de invitación; nil si el código es corto. El código va detrás de #, que el navegador no envía.
    static func link(_ code: String) -> String? {
        guard parse(code)?.secret != nil else { return nil }
        let c = Crockford.normalize(code)
        return page + c.prefix(idLength) + "-" + c.dropFirst(idLength)
    }

    static func secret(for dek: SymmetricKey, id: String) -> Data {
        Data(HMAC<SHA256>.authenticationCode(for: Data("AppParejas-invite-secret-v1|\(id)".utf8), using: dek)).prefix(secretBytes)
    }
    static func fullCode(id: String, secret: Data) -> String { id + Crockford.encode(secret) }

    /// Prueba de que se tiene el código completo, en Base64. Quien invita sube su SHA-256 (`joinHash`) y quien entra manda la
    /// prueba: el servidor comprueba que coinciden sin llegar a conocer el secreto.
    static func joinProof(secret: Data, id: String) -> String {
        HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: secret), salt: Data("AppParejas-invite-join-v1".utf8),
                               info: Data(id.utf8), outputByteCount: 32).data.base64EncodedString()
    }
    static func joinHash(_ proof: String) -> String { Data(SHA256.hash(data: Data(base64Encoded: proof) ?? Data())).base64EncodedString() }

    private static func wrapKey(_ secret: Data, id: String) -> SymmetricKey {
        HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: secret), salt: Data("AppParejas-invite-wrap-v1".utf8),
                               info: Data(id.utf8), outputByteCount: 32)
    }
    /// iv(12) | ct | tag(16), en Base64. El id entra en la clave: un blob no sirve con otro código.
    static func wrap(_ dek: SymmetricKey, secret: Data, id: String) throws -> String {
        guard let sealed = try AES.GCM.seal(dek.data, using: wrapKey(secret, id: id)).combined else { throw E2EE.Failure.badFormat }
        return sealed.base64EncodedString()
    }
    /// La clave del grupo, o nil si el secreto o el id no corresponden o el blob está dañado.
    static func unwrap(_ wrapped: String, secret: Data, id: String) -> SymmetricKey? {
        guard let buf = Data(base64Encoded: wrapped), let box = try? AES.GCM.SealedBox(combined: buf),
              let plain = try? AES.GCM.open(box, using: wrapKey(secret, id: id)), plain.count == 32 else { return nil }
        return SymmetricKey(data: plain)
    }

    /// Qué hacer al entrar, según lo escrito y lo que contestó el servidor (http = -1 sin red; blob nil = código viejo).
    static func plan(_ raw: String, http: Int, blob: String?) -> JoinPlan {
        guard let p = parse(raw) else { return .badFormat }
        if http == 404 { return .unknownCode }
        guard (200..<300).contains(http) else { return .network }
        guard let secret = p.secret, let blob else { return .legacy(id: p.id) }
        guard let dek = unwrap(blob, secret: secret, id: p.id) else { return .wrongSecret }
        return .withKey(id: p.id, dek: dek)
    }

    /// Para mostrar: grupos de cuatro; un código largo, en dos líneas.
    static func display(_ code: String) -> String {
        code.count <= idLength ? code.chunks(4).joined(separator: " ")
            : code.chunks(12).map { $0.chunks(4).joined(separator: " ") }.joined(separator: "\n")
    }
}

enum InviteError: Equatable {
    case full, session, notFound, network
    /// Motivo por el que no hay código, según el HTTP (-1 = sin red). nil = todo bien.
    init?(http: Int) {
        switch http {
        case 200..<300: return nil
        case 409: self = .full
        case 401: self = .session
        case 404: self = .notFound
        default: self = .network
        }
    }
}

// MARK: - Clave del grupo
/// Integrantes que esperan la clave. Solo se listan: se da a mano con «Dar acceso», nunca sola.
enum KeyShare {
    static func pending(me: String?, members: [Member]) -> [String] {
        members.filter { $0.userId != me && !$0.hasKey && $0.publicKey != nil }.map(\.userId)
    }
}

/// Quién tiene la clave del grupo, para avisar antes de que se pierda y para no esperar a quien ya no puede darla.
enum KeyHolders {
    case nobody, onlyMe, others
    /// `onlyMe` solo si hay alguien más en el grupo.
    static func of(me: String?, members: [Member]) -> KeyHolders {
        if members.isEmpty { return .others }
        if !members.contains(where: \.hasKey) { return .nobody }
        return members.count > 1 && !members.contains { $0.hasKey && $0.userId != me } ? .onlyMe : .others
    }
}

/// La clave pública de cada integrante, tal como este teléfono la vio la primera vez. Si el servidor da después otra distinta
/// para la misma persona, no se le sella nada (docs/E2EE-SPEC.md).
enum KeyPins {
    /// Integrantes cuya clave ya no es la que se recordaba. La mía no se mira: sale del teléfono, no del servidor.
    static func changed(_ pins: [String: String], members: [Member], me: String?) -> [String] {
        members.filter { m in m.userId != me && m.publicKey != nil && pins[m.userId].map { $0 != m.publicKey } == true }.map(\.userId)
    }
    /// Añade a quien aún no estaba. Una clave ya recordada no se cambia nunca.
    static func learn(_ pins: [String: String], members: [Member], me: String?) -> [String: String] {
        var out = pins
        for m in members where m.userId != me && out[m.userId] == nil { if let pub = m.publicKey { out[m.userId] = pub } }
        return out
    }
}

/// Cambio de clave del grupo cuando alguien sale (docs/E2EE-SPEC.md).
enum KeyRotation {
    /// A quién sellar la clave nueva: exactamente a quien tenía la anterior (el servidor lo exige). nil si a alguno le
    /// falta la clave pública o si yo no estoy entre ellos.
    static func recipients(me: String?, members: [Member]) -> [Member]? {
        let holders = members.filter(\.hasKey)
        guard let me, holders.contains(where: { $0.userId == me }), holders.allSatisfy({ $0.publicKey != nil }) else { return nil }
        return holders
    }
    /// Clave de la versión `target` bajando desde la vigente: chain[v] es la clave v-1 cifrada con la clave v.
    static func walk(to target: Int, from current: Int, dek: SymmetricKey, chain: [Int: String]) throws -> SymmetricKey? {
        guard target >= 0, target <= current else { return nil }
        var key = dek
        for v in stride(from: current, to: target, by: -1) {
            guard let link = chain[v] else { return nil }
            key = try E2EE.unwrapPrevKey(link, with: key)
        }
        return key
    }
}

// MARK: - Fotos
enum TileKind { case photo, deleting, waiting, tap }

extension Item {
    var kind: TileKind {
        if deleteAt != nil { return .deleting }
        if status == "shared" { return .photo }
        return confirmedByMe ? .waiting : .tap
    }
    var date: Date? { createdAt.map { Date(timeIntervalSince1970: $0 / 1000) } }
}

/// Segundos que faltan hasta `at` (milisegundos). Nunca negativo.
func secondsLeft(until at: Double, now: Date = Date()) -> Int { max(0, Int(at / 1000 - now.timeIntervalSince1970)) }

enum DayKind { case today, yesterday, date }

/// Las fotos del grupo en el orden en que se enseñan: las más nuevas primero, separadas por el día en que llegaron.
enum Timeline {
    /// `date` es el comienzo del día; nil si el servidor no dice cuándo llegaron.
    struct Day: Identifiable { let date: Date?; let items: [Item]; var id: Double { date?.timeIntervalSince1970 ?? -1 } }

    /// El servidor las manda de la más antigua a la más nueva; con la misma fecha se respeta ese orden, al revés.
    static func sorted(_ items: [Item]) -> [Item] {
        items.enumerated().sorted { a, b in
            let (x, y) = (a.element.createdAt ?? -.infinity, b.element.createdAt ?? -.infinity)
            return x == y ? a.offset > b.offset : x > y
        }.map(\.element)
    }
    static func days(_ items: [Item], calendar: Calendar = .current) -> [Day] {
        var out: [Day] = []
        for item in sorted(items) {
            let day = item.date.map { calendar.startOfDay(for: $0) }
            if let last = out.last, last.date == day { out[out.count - 1] = Day(date: day, items: last.items + [item]) }
            else { out.append(Day(date: day, items: [item])) }
        }
        return out
    }
    static func kind(_ day: Date, today: Date, calendar: Calendar = .current) -> DayKind {
        if calendar.isDate(day, inSameDayAs: today) { return .today }
        if let y = calendar.date(byAdding: .day, value: -1, to: today), calendar.isDate(day, inSameDayAs: y) { return .yesterday }
        return .date
    }
}

/// Miniaturas: lado corto de 400 píxeles, sin agrandar nunca ni pasar de 1600 en el largo.
enum Thumb {
    static let side = 400.0, maxLong = 1600.0
    static let maxBytes = 200 * 1024   // el servidor admite 256 KB, ya cifrada
    /// Lado largo de la miniatura de una imagen de ese tamaño.
    static func longSide(width: Double, height: Double) -> Double {
        let long = max(width, height)
        return max(1, (long * min(1, side / min(width, height), maxLong / long)).rounded())
    }
}

enum UploadResult: Equatable {
    case ok, keyChanged, groupFull, tooMany, tooBig, unreadable, failed
    /// Qué pasó con una foto subida, según la respuesta del servidor.
    init(http: Int, body: String) {
        switch http {
        case 200..<300: self = .ok
        case 409: self = body.contains("vault_items_limit") ? .groupFull : .keyChanged
        case 413: self = .tooBig
        case 429: self = .tooMany
        default: self = .failed
        }
    }
}

/// Fotos elegidas para subir a `group`, de una en una; `left` empieza por la que se está subiendo. Una foto que no se
/// puede subir se salta. Lo que afecta a todas (sin conexión, demasiadas seguidas) para la subida y guarda el resto.
struct Sending<T: Equatable>: Equatable {
    static var pickMax: Int { 20 }   // fotos que se pueden elegir de una vez
    let group: String
    var left: [T]
    var sent = 0, skipped = 0
    var stopped: UploadResult?

    var running: Bool { stopped == nil && !left.isEmpty }
    var total: Int { sent + skipped + left.count }
    var position: Int { min(sent + skipped + 1, total) }

    func after(_ r: UploadResult) -> Sending {
        var n = self
        switch r {
        case .ok: n.left.removeFirst(); n.sent += 1
        case .tooBig, .unreadable: n.left.removeFirst(); n.skipped += 1
        default: n.stopped = r
        }
        return n
    }
    /// Volver a empezar con las que faltan y, si se han elegido más, también con esas.
    func resume(adding more: [T] = []) -> Sending {
        Sending(group: group, left: (left + more).reduce(into: []) { if !$0.contains($1) { $0.append($1) } })
    }
    /// Quitar las que esperan. La que se está subiendo termina.
    func cancel() -> Sending { var n = self; n.left = Array(left.prefix(1)); return n }
}

// MARK: - Grupo
enum StatusKind { case none, deleting, screenshot, notice, nameHint }
/// Una sola franja de estado a la vez; lo que se puede deshacer va primero.
func pickStatus(screenshot: Bool, deleting: Int, notice: String?, needsName: Bool) -> StatusKind {
    if deleting > 0 { return .deleting }
    if screenshot { return .screenshot }
    if notice != nil { return .notice }
    return needsName ? .nameHint : .none
}

enum Names {
    static let max = 40
    static func clean(_ n: String) -> String {
        String(n.split(whereSeparator: \.isWhitespace).joined(separator: " ").prefix(max))
    }
    /// Nombre de un integrante; sin nombre, «Miembro N» (N = posición en el grupo).
    static func of(_ userId: String, in members: [MemberName], member: (Int) -> String) -> String {
        let i = members.firstIndex { $0.userId == userId }
        if let i, let n = members[i].name, !n.trimmingCharacters(in: .whitespaces).isEmpty { return n }
        return member((i ?? members.count) + 1)
    }
    /// «Ana (tú), Beto».
    static func header(_ members: [MemberName], me: String?, you: String, member: (Int) -> String) -> String {
        members.map { m in
            let base = of(m.userId, in: members, member: member)
            return m.userId == me && !(m.name ?? "").trimmingCharacters(in: .whitespaces).isEmpty ? "\(base) (\(you))" : base
        }.joined(separator: ", ")
    }
}

enum GroupEvents {
    /// El aviso más reciente de alguien que entró o salió, si es de las últimas 24 horas. Mi propia entrada no cuenta.
    static func latest(_ events: [GroupEvent], now: Date = Date(), me: String? = nil) -> GroupEvent? {
        events.filter { $0.kind != "joined" || $0.userId != me }.max { $0.at < $1.at }
            .flatMap { now.timeIntervalSince1970 - $0.at / 1000 < 86_400 ? $0 : nil }
    }
}

/// Motivos de una denuncia. El valor es lo que entiende el servidor.
enum ReportReason: String, CaseIterable, Identifiable {
    case minor, consent, harassment, illegal, other
    var id: String { rawValue }
    static let maxDetails = 1000
}

// MARK: - Cuenta
/// Términos de uso. Al cambiar la versión se vuelve a pedir que se acepten. Es la fecha de /terminos y /terms.
enum Terms { static let version = "2026-12-23" }

enum Birth {
    /// El día elegido en el calendario del teléfono, como «aaaa-mm-dd».
    static func iso(_ date: Date, calendar: Calendar = .current) -> String {
        var g = Calendar(identifier: .gregorian); g.timeZone = calendar.timeZone
        let c = g.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
    }
}

enum RecoveryStep { case nothing, showPending, create
    /// Qué hacer con el código de recuperación al entrar. `pendingOpens`: hay un código sin confirmar en este teléfono y
    /// abre la copia que guarda el servidor (si no la abre es de otra cuenta y no se enseña).
    static func next(onServer: Bool, pendingOpens: Bool) -> RecoveryStep {
        onServer ? (pendingOpens ? .showPending : .nothing) : .create
    }
}

/// «Recordármelo mañana»: el código deja de salir durante un día. Un reloj que se atrasa no lo alarga.
enum RecoverySnooze {
    static let seconds = 86_400.0
    static func active(until: Double, now: Double) -> Bool { now < until && until - now <= seconds }
}

/// Al volver a la app tras 30 segundos fuera se pide otra vez Face ID.
enum Relock {
    static func needed(away: Duration?) -> Bool { away.map { $0 >= .seconds(30) } ?? false }
}

// MARK: - Avisos
/// Avisos sin contenido (lo demás, en News.swift). Las horas de lo nuevo son siempre las del servidor, en milisegundos.
enum News {
    static let every = 30 * 60.0
    private static let renewAfter = 7 * 86_400.0       // la llave dura 30 días en el servidor

    /// `told`: lo último de lo que ya se avisó o que ya se pudo ver con la app abierta.
    static func tell(_ latest: Double, told: Double, visible: Bool) -> Bool { !visible && latest > told }

    static func renew(_ token: String?, since: Double, now: Double) -> Bool { token == nil || !(0...renewAfter).contains(now - since) }

    /// Lo último visto en cada grupo. Un grupo del que no se sabía nada empieza al día, para que no salgan todos con novedades
    /// la primera vez; los que ya no están se olvidan. `open` es el que está abierto en pantalla.
    static func seen(_ before: [String: Double], _ now: [VaultSummary], open: String?) -> [String: Double] {
        Dictionary(now.map { v in (v.id, v.id == open ? v.latestAt ?? 0 : before[v.id] ?? v.latestAt ?? 0) }) { a, _ in a }
    }
    static func fresh(_ v: VaultSummary, _ seen: [String: Double]) -> Bool { (v.latestAt ?? 0) > seen[v.id] ?? v.latestAt ?? 0 }
}
