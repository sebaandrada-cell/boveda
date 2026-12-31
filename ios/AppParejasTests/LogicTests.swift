// LogicTests.swift — Reglas de la app. Los casos son los de Android (android/app/src/test), para que las dos se comporten igual.

import XCTest
import CryptoKit
@testable import AppParejas

private func hex(_ s: String) -> Data { Data(s.chunks(2).map { UInt8($0, radix: 16)! }) }
private func json<T: Decodable>(_ s: String) -> T { try! JSONDecoder().decode(T.self, from: Data(s.utf8)) }

final class KeyRotationTests: XCTestCase {
    // Vector de docs/E2EE-SPEC.md.
    private let dek1 = SymmetricKey(data: hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"))
    private let dek0 = SymmetricKey(data: hex("ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100"))
    private let link1 = "AAAAAAAAAAAAAAAAhQMHwLJqsZ49NxOD2yiIbjQc72Jjt3qJ5jDcei/a4qnt3TEJPOC9UUfFEu+h2qLJ"

    func testBajaPorLaCadena() throws {
        XCTAssertEqual(try KeyRotation.walk(to: 0, from: 1, dek: dek1, chain: [1: link1]), dek0)
        XCTAssertEqual(try KeyRotation.walk(to: 1, from: 1, dek: dek1, chain: [:]), dek1)
        XCTAssertNil(try KeyRotation.walk(to: 0, from: 2, dek: dek1, chain: [1: link1]))   // falta el eslabón 2
        XCTAssertNil(try KeyRotation.walk(to: 3, from: 1, dek: dek1, chain: [:]))
        XCTAssertThrowsError(try KeyRotation.walk(to: 0, from: 1, dek: dek0, chain: [1: link1]))
        XCTAssertEqual(try E2EE.unwrapPrevKey(E2EE.wrapPrevKey(dek0, with: dek1), with: dek1), dek0)
    }

    private func m(_ id: String, _ hasKey: Bool, _ pub: String? = "pk") -> Member { Member(userId: id, publicKey: pub, hasKey: hasKey) }
    func testSoloParaQuienTeniaLaClave() {
        XCTAssertEqual(KeyRotation.recipients(me: "yo", members: [m("yo", true), m("ana", true), m("nuevo", false)])?.map(\.userId), ["yo", "ana"])
        XCTAssertNil(KeyRotation.recipients(me: "yo", members: [m("yo", false), m("ana", true)]))
        XCTAssertNil(KeyRotation.recipients(me: "yo", members: [m("yo", true), m("ana", true, nil)]))
        XCTAssertNil(KeyRotation.recipients(me: nil, members: [m("yo", true)]))
    }
}

final class InviteKeyTests: XCTestCase {
    private let id = "AB12CD34"
    private let dek = SymmetricKey(data: Data((0..<32).map { UInt8(truncatingIfNeeded: $0 * 7 + 3) }))
    private let otherDek = SymmetricKey(data: Data((0..<32).map { UInt8(truncatingIfNeeded: $0 * 5 + 1) }))
    private var secret: Data { InviteKey.secret(for: dek, id: id) }
    private var full: String { InviteKey.fullCode(id: id, secret: secret) }

    func testLeeLoEscrito() {
        XCTAssertEqual(Crockford.normalize(" ab12-cd34 \n"), id)
        XCTAssertEqual(Crockford.normalize("OoIl"), "0011")
        XCTAssertEqual(InviteKey.parse("ab12 cd34")?.id, id)
        XCTAssertNil(InviteKey.parse("ab12 cd34")?.secret)
        for bad in ["", "AB12", "AB12CD34EF", id + String(repeating: "!", count: 16)] { XCTAssertNil(InviteKey.parse(bad), bad) }
        XCTAssertEqual(full.count, 24)
        XCTAssertEqual(InviteKey.parse(full.lowercased().chunks(4).joined(separator: " "))?.secret, secret)
        XCTAssertNotEqual(secret, InviteKey.secret(for: dek, id: "AB12CD35"))
        XCTAssertNotEqual(secret, InviteKey.secret(for: otherDek, id: id))
    }

    func testEnvuelveLaClave() throws {
        let w = try InviteKey.wrap(dek, secret: secret, id: id)
        XCTAssertEqual(InviteKey.unwrap(w, secret: secret, id: id), dek)
        XCTAssertNotEqual(w, try InviteKey.wrap(dek, secret: secret, id: id))
        XCTAssertNil(InviteKey.unwrap(w, secret: InviteKey.secret(for: otherDek, id: id), id: id))
        XCTAssertNil(InviteKey.unwrap(w, secret: secret, id: "FFFFFFFF"))
        var raw = Data(base64Encoded: w)!; raw[raw.count - 1] ^= 1
        XCTAssertNil(InviteKey.unwrap(raw.base64EncodedString(), secret: secret, id: id))
        XCTAssertNil(InviteKey.unwrap("not base64 !!", secret: secret, id: id))
    }

    func testEncuentraElCodigoEnUnTexto() {
        let link = InviteKey.link(full)!, spaced = full.chunks(4).joined(separator: " ")
        XCTAssertEqual(link, "https://sebaandrada-cell.github.io/boveda-web/i/#AB12CD34-" + full.dropFirst(8))
        for text in [full, full.lowercased(), spaced, link, "Te invito a mi grupo en Bóveda. Ábrelo desde tu Android: \(link) Caduca el 4 de enero.",
                     "escribe este código: \(spaced). Caduca pronto", "Para este caso usa esta: \(spaced)\nVale", "(\(full))"] {
            XCTAssertEqual(InviteKey.find(text), full, text)
        }
        for text in ["", "hola", String(full.dropLast()), full + "A", id, "esta casa azul como otra cosa", "https://sebaandrada-cell.github.io/boveda-web/"] {
            XCTAssertNil(InviteKey.find(text), text)
        }
        XCTAssertNil(InviteKey.link(id))
        XCTAssertEqual(InviteKey.display(id), "AB12 CD34")
        XCTAssertEqual(InviteKey.display("AB12CD34EFGHJKMNPQRSTVWX"), "AB12 CD34 EFGH\nJKMN PQRS TVWX")
    }

    // Vector de docs/E2EE-SPEC.md: secreto 00..09, id AB12CD34.
    func testPruebaDeEntrada() {
        let proof = InviteKey.joinProof(secret: Data(0..<10), id: "AB12CD34")
        XCTAssertEqual(proof, "7OKrEk9IBO0u5LQ3kWHoc9Ct8EHBvzwI+nLXzgdAhck=")
        XCTAssertEqual(InviteKey.joinHash(proof), "+FEDYakW/boCyEum45LE/0ZuExsoUUIOnwMTm0xqPO4=")
    }

    func testQueHacerAlEntrar() throws {
        let blob = try InviteKey.wrap(dek, secret: secret, id: id)
        XCTAssertEqual(InviteKey.plan("AB12", http: 200, blob: nil), .badFormat)
        XCTAssertEqual(InviteKey.plan(full, http: 404, blob: nil), .unknownCode)
        XCTAssertEqual(InviteKey.plan(full, http: 500, blob: nil), .network)
        XCTAssertEqual(InviteKey.plan(full, http: -1, blob: nil), .network)
        XCTAssertEqual(InviteKey.plan(full, http: 200, blob: blob), .withKey(id: id, dek: dek))
        XCTAssertEqual(InviteKey.plan(InviteKey.fullCode(id: id, secret: InviteKey.secret(for: otherDek, id: id)), http: 200, blob: blob), .wrongSecret)
        XCTAssertEqual(InviteKey.plan("ab12cd34", http: 200, blob: blob), .legacy(id: id))
        XCTAssertEqual(InviteKey.plan(full, http: 200, blob: nil), .legacy(id: id))
    }
}

final class TimelineTests: XCTestCase {
    private var madrid: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Madrid")!; return c }
    private func at(_ y: Int, _ mo: Int, _ d: Int, _ h: Int = 0, _ mi: Int = 0) -> Date { madrid.date(from: DateComponents(year: y, month: mo, day: d, hour: h, minute: mi))! }
    private func item(_ id: String, _ at: Date?) -> Item {
        Item(id: id, status: "shared", uploader: "u", confirmedByMe: true, confirmations: 1, createdAt: at.map { $0.timeIntervalSince1970 * 1000 })
    }

    func testLoNuevoArribaPorDias() {
        let d = Timeline.days([item("a", at(2026, 12, 26, 14, 20)), item("b", at(2026, 12, 28, 23, 59)), item("c", at(2026, 12, 29, 0, 1)),
                               item("d", at(2026, 12, 29, 21, 32))], calendar: madrid)
        XCTAssertEqual(d.map(\.date), [at(2026, 12, 29), at(2026, 12, 28), at(2026, 12, 26)])
        XCTAssertEqual(d.map { $0.items.map(\.id) }, [["d", "c"], ["b"], ["a"]])
        XCTAssertEqual(Timeline.sorted([item("a", at(2026, 1, 1)), item("b", at(2026, 1, 1))]).map(\.id), ["b", "a"])
        let old = Timeline.days([item("a", nil), item("b", nil)], calendar: madrid)      // servidor sin fechas
        XCTAssertEqual(old.count, 1); XCTAssertNil(old[0].date); XCTAssertEqual(old[0].items.map(\.id), ["b", "a"])
        XCTAssertTrue(Timeline.days([]).isEmpty)
    }
    func testDias() {
        let today = at(2027, 1, 1, 12)
        XCTAssertEqual(Timeline.kind(at(2027, 1, 1), today: today, calendar: madrid), .today)
        XCTAssertEqual(Timeline.kind(at(2026, 12, 31), today: today, calendar: madrid), .yesterday)
        XCTAssertEqual(Timeline.kind(at(2026, 12, 30), today: today, calendar: madrid), .date)
        XCTAssertEqual(Timeline.kind(at(2027, 1, 2), today: today, calendar: madrid), .date)   // reloj atrasado
        XCTAssertEqual(Birth.iso(at(1990, 5, 7, 23, 30), calendar: madrid), "1990-05-07")
    }
    func testMiniaturas() {
        XCTAssertEqual(Thumb.longSide(width: 1536, height: 2048), 533)
        XCTAssertEqual(Thumb.longSide(width: 300, height: 200), 300)       // no se agranda
        XCTAssertEqual(Thumb.longSide(width: 2048, height: 205), 1600)     // panorámica
        XCTAssertEqual(Thumb.longSide(width: 20000, height: 5), 1600)
    }
    func testDatosDelServidor() {
        let new: Item = json(#"{"id":"a","status":"shared","uploader":"u","mime":"image/jpeg","confirmedByMe":true,"confirmations":1,"deleteAt":null,"keyVersion":3,"createdAt":1798495216000,"hasThumb":true}"#)
        XCTAssertEqual(new.keyVersion, 3); XCTAssertEqual(new.createdAt, 1798495216000); XCTAssertEqual(new.hasThumb, true); XCTAssertEqual(new.kind, .photo)
        let old: Item = json(#"{"id":"a","status":"pending","uploader":"u","confirmedByMe":false,"confirmations":1}"#)
        XCTAssertNil(old.createdAt); XCTAssertNil(old.hasThumb); XCTAssertEqual(old.kind, .tap)
    }
}

final class SendingTests: XCTestCase {
    private let three = Sending(group: "g", left: ["a", "b", "c"])

    func testDeUnaEnUna() {
        XCTAssertTrue(three.running); XCTAssertEqual(three.position, 1); XCTAssertEqual(three.total, 3)
        let s = three.after(.ok)
        XCTAssertEqual(s.left, ["b", "c"]); XCTAssertEqual(s.position, 2); XCTAssertEqual(s.total, 3)
        let end = s.after(.ok).after(.ok)
        XCTAssertFalse(end.running); XCTAssertEqual(end.sent, 3); XCTAssertEqual(end.position, 3)
    }
    func testSaltaSoloLaMala() {
        let end = three.after(.tooBig).after(.ok).after(.unreadable)
        XCTAssertFalse(end.running); XCTAssertNil(end.stopped); XCTAssertEqual(end.sent, 1); XCTAssertEqual(end.skipped, 2)
    }
    func testSeParaYGuardaElResto() {
        for why in [UploadResult.failed, .tooMany, .groupFull, .keyChanged] {
            let s = three.after(.ok).after(why)
            XCTAssertFalse(s.running); XCTAssertEqual(s.stopped, why); XCTAssertEqual(s.left, ["b", "c"])
            XCTAssertTrue(s.resume().running); XCTAssertEqual(s.resume().total, 2)
            XCTAssertEqual(s.resume(adding: ["c", "d"]).left, ["b", "c", "d"])
        }
    }
    func testCancelarDejaTerminarLaQueSube() {
        let s = three.after(.ok).cancel()
        XCTAssertEqual(s.left, ["b"]); XCTAssertFalse(s.after(.ok).running)
    }
    func testRespuestaDelServidor() {
        XCTAssertEqual(UploadResult(http: 200, body: ""), .ok)
        XCTAssertEqual(UploadResult(http: 409, body: #"{"error":"stale_key"}"#), .keyChanged)
        XCTAssertEqual(UploadResult(http: 409, body: #"{"error":"vault_items_limit"}"#), .groupFull)
        XCTAssertEqual(UploadResult(http: 413, body: ""), .tooBig)
        XCTAssertEqual(UploadResult(http: 429, body: ""), .tooMany)
        XCTAssertEqual(UploadResult(http: 500, body: ""), .failed)
    }
}

final class GroupTests: XCTestCase {
    func testNombres() {
        XCTAssertEqual(Names.clean("  Ana   Maria "), "Ana Maria"); XCTAssertEqual(Names.clean(String(repeating: "x", count: 100)).count, 40)
        let ms = [MemberName(userId: "a", name: "Ana"), MemberName(userId: "b", name: nil), MemberName(userId: "c", name: " ")]
        XCTAssertEqual(Names.header(ms, me: "a", you: "tú") { "Miembro \($0)" }, "Ana (tú), Miembro 2, Miembro 3")
        XCTAssertEqual(Names.header([], me: "a", you: "tú") { "\($0)" }, "")
    }
    func testUnaSolaFranja() {
        XCTAssertEqual(pickStatus(screenshot: false, deleting: 0, notice: nil, needsName: false), .none)
        XCTAssertEqual(pickStatus(screenshot: true, deleting: 2, notice: "x", needsName: true), .deleting)
        XCTAssertEqual(pickStatus(screenshot: true, deleting: 0, notice: "x", needsName: true), .screenshot)
        XCTAssertEqual(pickStatus(screenshot: false, deleting: 0, notice: "x", needsName: true), .notice)
        XCTAssertEqual(pickStatus(screenshot: false, deleting: 0, notice: nil, needsName: true), .nameHint)
    }
    func testAvisosDelGrupo() {
        let day = 86_400_000.0, now = Date(timeIntervalSince1970: 2 * 86_400 + 1)
        let old = GroupEvent(kind: "left", by: "x", userId: "x", name: "X", at: 0), recent = GroupEvent(kind: "removed", by: "a", userId: "b", name: "B", at: 2 * day)
        XCTAssertEqual(GroupEvents.latest([old, recent], now: now), recent)
        XCTAssertNil(GroupEvents.latest([old], now: now))
        let join = GroupEvent(kind: "joined", by: "b", userId: "b", name: nil, at: 2 * day)
        XCTAssertEqual(GroupEvents.latest([join], now: now, me: "a"), join)
        XCTAssertNil(GroupEvents.latest([join], now: now, me: "b"))
    }
    func testInvitacion() {
        XCTAssertNil(InviteError(http: 200)); XCTAssertEqual(InviteError(http: 409), .full); XCTAssertEqual(InviteError(http: -1), .network)
    }
}

/// Los mismos casos que NewsTest.kt.
final class NewsTests: XCTestCase {
    private func v(_ id: String, _ at: Double?) -> VaultSummary { VaultSummary(id: id, name: nil, status: "active", memberCount: 2, maxMembers: 5, latestAt: at) }
    func testCuandoSeAvisa() {
        XCTAssertTrue(News.tell(200, told: 100, visible: false))
        XCTAssertFalse(News.tell(200, told: 200, visible: false))      // ya avisado
        XCTAssertFalse(News.tell(150, told: 200, visible: false))      // se borró lo último
        XCTAssertFalse(News.tell(0, told: 0, visible: false))
        XCTAssertFalse(News.tell(200, told: 100, visible: true))       // con la app abierta
    }
    func testRenovarLaLlave() {
        let day = 86_400.0
        XCTAssertTrue(News.renew(nil, since: 0, now: 10 * day)); XCTAssertFalse(News.renew("k", since: 9 * day, now: 10 * day))
        XCTAssertTrue(News.renew("k", since: 2 * day, now: 10 * day)); XCTAssertTrue(News.renew("k", since: 11 * day, now: 10 * day))   // reloj atrasado
    }
    func testGruposConNovedades() {
        let first = News.seen([:], [v("a", 100), v("b", 0)], open: nil), now = [v("a", 100), v("b", 300)]
        XCTAssertFalse(News.fresh(now[0], first)); XCTAssertTrue(News.fresh(now[1], first))
        XCTAssertEqual(News.seen(first, now, open: nil), first)        // en la lista no se da por visto
        let opened = News.seen(first, now, open: "b")
        XCTAssertFalse(News.fresh(now[1], opened)); XCTAssertFalse(News.fresh(v("c", 500), opened))
        XCTAssertFalse(News.fresh(v("a", nil), opened))                // un servidor que aún no lo dice
        XCTAssertEqual(Set(News.seen(opened, [now[0]], open: nil).keys), ["a"])
    }
}

final class AccountTests: XCTestCase {
    func testCodigoDeRecuperacion() {
        XCTAssertEqual(RecoveryStep.next(onServer: false, pendingOpens: false), .create)
        XCTAssertEqual(RecoveryStep.next(onServer: true, pendingOpens: true), .showPending)
        XCTAssertEqual(RecoveryStep.next(onServer: true, pendingOpens: false), .nothing)
        let day = RecoverySnooze.seconds
        XCTAssertFalse(RecoverySnooze.active(until: 0, now: 1000)); XCTAssertTrue(RecoverySnooze.active(until: 1000 + day, now: 1000))
        XCTAssertFalse(RecoverySnooze.active(until: 1000, now: 1000)); XCTAssertFalse(RecoverySnooze.active(until: 1000 + day, now: 0))   // reloj atrasado
    }
    func testBloqueoAlVolver() {
        XCTAssertFalse(Relock.needed(away: nil)); XCTAssertFalse(Relock.needed(away: .milliseconds(29_999))); XCTAssertTrue(Relock.needed(away: .seconds(30)))
    }
    /// Una foto con el lugar dentro sale sin él, y derecha aunque la cámara la guardara girada.
    func testFotoSinMetadatos() throws {
        let raw = photo(CGSize(width: 3000, height: 2000), orientation: 6)
        let clean = try XCTUnwrap(ImageUtil.normalizeJPEG(raw))
        let src = CGImageSourceCreateWithData(clean as CFData, nil)!
        let p = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as! [CFString: Any]
        XCTAssertNotNil((CGImageSourceCopyPropertiesAtIndex(CGImageSourceCreateWithData(raw as CFData, nil)!, 0, nil) as! [CFString: Any])[kCGImagePropertyGPSDictionary])
        XCTAssertNil(p[kCGImagePropertyGPSDictionary])
        XCTAssertEqual(p[kCGImagePropertyPixelHeight] as? Int, 2048); XCTAssertEqual((p[kCGImagePropertyOrientation] as? Int) ?? 1, 1)
        XCTAssertLessThanOrEqual(try XCTUnwrap(ImageUtil.thumbnail(clean)).count, Thumb.maxBytes)
        XCTAssertNil(ImageUtil.normalizeJPEG(Data("no es una foto".utf8)))
    }
}

/// Un JPEG de un color, con lugar y orientación en los metadatos.
func photo(_ size: CGSize, orientation: Int = 1, color: UIColor = .magenta) -> Data {
    let f = UIGraphicsImageRendererFormat(); f.scale = 1
    let image = UIGraphicsImageRenderer(size: size, format: f).image { c in color.setFill(); c.fill(CGRect(origin: .zero, size: size)) }
    let out = NSMutableData()
    let dst = CGImageDestinationCreateWithData(out, "public.jpeg" as CFString, 1, nil)!
    CGImageDestinationAddImage(dst, image.cgImage!, [kCGImagePropertyOrientation: orientation,
        kCGImagePropertyGPSDictionary: [kCGImagePropertyGPSLatitude: 40.4, kCGImagePropertyGPSLatitudeRef: "N"]] as CFDictionary)
    CGImageDestinationFinalize(dst)
    return out as Data
}
