// API.swift — Cliente HTTP y datos que manda el servidor. La sesión y las claves están en Session.swift.

import Foundation

// MARK: - Datos
struct VaultInfo: Decodable {
    let id: String; let name: String?; let status: String
    var destroyAt: Double?; var destroyedBy: String?
    var memberCount: Int?; var maxMembers: Int?
    var keyVersion: Int?; var rekeyNeeded: Bool?
}
struct VaultSummary: Decodable, Identifiable {
    let id: String; let name: String?; let status: String; let memberCount: Int; let maxMembers: Int
    var latestAt: Double?             // lo último que hizo otra persona: subir una foto o entrar (ms)
}
struct VaultsResponse: Decodable { let vaults: [VaultSummary] }
struct Item: Decodable, Identifiable, Equatable {
    let id: String; let status: String; let uploader: String
    let confirmedByMe: Bool; let confirmations: Int
    var deleteAt: Double?; var deletedBy: String?
    var keyVersion: Int?              // versión de la clave con que se cifró
    var createdAt: Double?            // cuándo llegó (ms)
    var hasThumb: Bool?
}
struct ScreenshotAlert: Decodable { let userId: String; let at: Double }
struct MemberName: Decodable, Identifiable, Equatable { let userId: String; let name: String?; var id: String { userId } }
/// Alguien entró o salió: «joined», «removed» (lo sacó `by`) o «left».
struct GroupEvent: Decodable, Equatable { let kind: String; let by: String; let userId: String; let name: String?; let at: Double }
struct VaultResponse: Decodable {
    let me: String?; let vault: VaultInfo?
    var memberNames: [MemberName]?; var myName: String?; var items: [Item]?; var alerts: [ScreenshotAlert]?
    var events: [GroupEvent]?; var joins: [GroupEvent]?
}
struct Member: Decodable { let userId: String; let publicKey: String?; let hasKey: Bool }
struct MembersResponse: Decodable { let members: [Member] }
/// Mi clave del grupo, sellada (nil si aún no me la dieron), y su versión vigente.
struct MyKey: Decodable { let wrappedDek: String?; var keyVersion: Int? }
struct KeyChain: Decodable { struct Link: Decodable { let version: Int; let wrappedPrev: String }; let chain: [Link] }
struct Recovery: Decodable { let wrappedPrivateKey: String?; let publicKey: String? }
struct InviteCode: Decodable { let inviteCode: String; var expiresAt: Double? }
struct InviteKeyBlob: Decodable { let inviteKey: String? }
struct Blocks: Decodable { let blocks: [MemberName] }
struct Tokens: Decodable { let token: String; let refreshToken: String; var userId: String? }

// MARK: - HTTP
/// El servidor contestó con un error. `body` es su JSON, por ejemplo {"error":"email_taken"}.
struct HTTPError: Error, CustomStringConvertible {
    let code: Int; let body: String
    var description: String { "HTTP \(code) \(body)" }
}

struct API {
    /// DEBUG: servidor local, para el simulador (en un iPhone de verdad, la IP del Mac en la red). RELEASE: producción.
    #if DEBUG
    static let baseURL = "http://localhost:3000"
    #else
    static let baseURL = "https://parejas.duckdns.org"
    #endif

    // Sin caché en disco: ni las fotos cifradas ni los nombres del grupo quedan en el teléfono.
    private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.urlCache = nil; c.timeoutIntervalForRequest = 20
        return URLSession(configuration: c)
    }()

    var token: String?

    /// Devuelve el código HTTP y el cuerpo. Solo lanza si no hay respuesta.
    func send(_ method: String, _ path: String, json: [String: Any]? = nil, blob: Data? = nil, keyVersion: Int? = nil) async throws -> (code: Int, data: Data) {
        guard let url = URL(string: Self.baseURL + path) else { throw URLError(.badURL) }
        var r = URLRequest(url: url)
        r.httpMethod = method
        if let token { r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let json {
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = try JSONSerialization.data(withJSONObject: json)
        } else if let blob {
            r.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
            r.setValue("image/jpeg", forHTTPHeaderField: "X-Mime")
            r.httpBody = blob
        }
        if let keyVersion { r.setValue(String(keyVersion), forHTTPHeaderField: "X-Key-Version") }
        let (data, resp) = try await Self.http.data(for: r)
        return ((resp as? HTTPURLResponse)?.statusCode ?? -1, data)
    }

    /// Sin sesión: registro, entrada y códigos por correo. Lanza HTTPError si no es un 2xx.
    @discardableResult
    static func open(_ path: String, _ json: [String: Any]) async throws -> Data {
        try check(await API().send("POST", path, json: json))
    }
    @discardableResult
    static func check(_ r: (code: Int, data: Data)) throws -> Data {
        guard (200..<300).contains(r.code) else { throw HTTPError(code: r.code, body: String(decoding: r.data, as: UTF8.self)) }
        return r.data
    }
}
