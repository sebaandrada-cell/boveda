// FlowTests.swift — La sesión de verdad contra el servidor de verdad (tools/prueba-android/servidor.mjs), sin pantallas.
// Ana usa la app; Lucía es la otra persona y la maneja el servidor de pruebas. Solo corre con BOVEDA_SERVIDOR=1.

import XCTest
@testable import AppParejas

@MainActor
final class FlowTests: XCTestCase {
    private func control(_ path: String) async throws -> [String: Any] {
        let url = URL(string: "http://localhost:3001/" + path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed)!)!
        let (data, r) = try await URLSession.shared.data(from: url)
        XCTAssertEqual((r as? HTTPURLResponse)?.statusCode, 200, String(decoding: data, as: UTF8.self))
        return try JSONSerialization.jsonObject(with: data) as? [String: Any] ?? [:]
    }
    private func upload(_ a: Session, _ photos: [Data]) async throws {
        a.send(photos.map { .camera(UUID(), $0) })
        for _ in 0..<300 where a.sending?.running == true { try await Task.sleep(for: .milliseconds(100)) }
        XCTAssertNil(a.sending?.stopped)
        XCTAssertNil(a.sending)
        await a.refresh()
    }

    func testRecorrido() async throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["BOVEDA_SERVIDOR"] == "1", "sin servidor de pruebas")
        for k in [Keychain.Key.access, .refresh, .privateKey, .pendingRecovery, .news] { try Keychain.write(nil, k) }
        let email = "ana@example.com", password = "ejemplo-1234"

        // Cuenta
        let ana = Session()
        XCTAssertFalse(ana.loggedIn)
        await ana.register(name: " Ana ", email: email, password: password, birthDate: "1990-05-17")
        XCTAssertNil(ana.error); XCTAssertEqual(ana.pendingVerifyEmail, email)
        await ana.verifyEmail("000000")
        XCTAssertNotNil(ana.error); XCTAssertFalse(ana.loggedIn)
        let mail = try await control("correo?para=\(email)")
        await ana.verifyEmail(try XCTUnwrap(mail["codigo"] as? String))
        XCTAssertNil(ana.error); XCTAssertTrue(ana.loggedIn); XCTAssertFalse(ana.termsOk)
        await ana.acceptTerms()
        XCTAssertTrue(ana.termsOk)
        var state = try await control("estado?email=\(email)")
        XCTAssertEqual(state["terminos"] as? String, Terms.version)

        // Código de recuperación: si la app se cierra antes de guardarlo, sale el mismo.
        await ana.refresh()
        let firstCode = try XCTUnwrap(ana.recoveryCode)
        let reopened = Session()
        XCTAssertTrue(reopened.loggedIn); XCTAssertFalse(reopened.unlocked); XCTAssertTrue(reopened.termsOk)
        await reopened.refresh()
        XCTAssertEqual(reopened.recoveryCode, firstCode)
        ana.recoverySaved()
        XCTAssertNil(ana.recoveryCode)

        // Grupo de una persona: ya se pueden guardar fotos.
        await ana.createGroup("Nosotros")
        XCTAssertNil(ana.error); XCTAssertFalse(ana.waitingForKey); XCTAssertEqual(ana.vault?.memberCount, 1)
        try await upload(ana, [photo(CGSize(width: 1200, height: 1600)), Data("no es una foto".utf8)])
        XCTAssertNotNil(ana.error)                                  // la que no se puede abrir se dice, y la otra sube
        let mine = try XCTUnwrap(ana.items.first)
        XCTAssertEqual(ana.items.count, 1); XCTAssertEqual(mine.kind, .photo); XCTAssertEqual(mine.hasThumb, true)
        let group = try XCTUnwrap(ana.currentVaultId)

        // Lucía entra con el código largo, abre la foto de Ana y sube otra.
        let fetched = await ana.fetchInviteCode()
        let code = try XCTUnwrap(fetched)
        XCTAssertEqual(code.count, 24)
        _ = try await control("entra?codigo=\(code)")
        let seen = try await control("confirma")
        let photos = try XCTUnwrap(seen["fotos"] as? [[String: Any]])
        XCTAssertEqual(photos.count, 1); XCTAssertEqual(photos[0]["jpg"] as? Bool, true); XCTAssertEqual(photos[0]["enClaro"] as? Bool, false)
        XCTAssertGreaterThan(photos[0]["mini"] as? Int ?? 0, 0)
        await ana.refresh()
        XCTAssertTrue(ana.pendingMembers.isEmpty); XCTAssertTrue(ana.events.contains { $0.kind == "joined" })
        let hers = try XCTUnwrap(ana.items.first { $0.uploader != ana.myUserId })
        XCTAssertEqual(hers.kind, .tap)
        await ana.confirm(hers.id)
        XCTAssertEqual(ana.items.first { $0.id == hers.id }?.kind, .photo)
        let full = await ana.content(hers), small = await ana.thumb(hers)
        XCTAssertNotNil(full.flatMap(UIImage.init(data:))); XCTAssertNotNil(small)

        // Avisos: con su llave, una vez por novedad, y la lista marca el grupo hasta que se abre.
        func check(visible: Bool = false) async -> Bool { await NewsAlerts.check(visible: visible) }
        func keys() async throws -> Int? { try await control("estado?email=\(email)")["llaves"] as? Int }
        var told = await check()
        XCTAssertFalse(told); XCTAssertFalse(ana.newsOn)
        await ana.enableNews()
        XCTAssertNil(ana.error); XCTAssertTrue(ana.newsOn); XCTAssertNotNil(try Keychain.read(.news))
        told = await check(); XCTAssertFalse(told)                  // lo de antes ya se había visto
        _ = try await control("novedad")
        told = await check(visible: true); XCTAssertFalse(told)
        told = await check(); XCTAssertTrue(told)
        told = await check(); XCTAssertFalse(told)
        ana.closeGroup(); await ana.refresh()
        XCTAssertTrue(News.fresh(try XCTUnwrap(ana.vaults.first), ana.newsSeen))
        await ana.openGroup(group)
        XCTAssertFalse(News.fresh(try XCTUnwrap(ana.vaults.first), ana.newsSeen))
        var count = try await keys(); XCTAssertEqual(count, 1)
        await ana.disableNews()
        count = try await keys(); XCTAssertEqual(count, 0)
        XCTAssertFalse(ana.newsOn); XCTAssertNil(try Keychain.read(.news))
        await ana.enableNews()                                      // se quedan activados para ver que cerrar sesión los quita

        // Borrar con tiempo para deshacer.
        await ana.deleteItem(mine.id)
        XCTAssertEqual(ana.items.first { $0.id == mine.id }?.kind, .deleting)
        await ana.undoDeletes()
        XCTAssertEqual(ana.items.first { $0.id == mine.id }?.kind, .photo)

        // Al sacarla cambia la clave: lo nuevo va con la nueva y lo antiguo se sigue abriendo, también en otra sesión.
        let lucia = try XCTUnwrap(ana.members.first { $0.name == "Lucía" })
        await ana.removeMember(lucia.userId)
        XCTAssertNil(ana.error); XCTAssertEqual(ana.vault?.keyVersion, 1); XCTAssertEqual(ana.vault?.rekeyNeeded, false)
        XCTAssertEqual(ana.items.map(\.id), [mine.id]); XCTAssertEqual(ana.events.first { $0.kind == "removed" }?.name, "Lucía")
        try await upload(ana, [photo(CGSize(width: 900, height: 700))])
        XCTAssertEqual(ana.items.map { $0.keyVersion ?? 0 }.sorted(), [0, 1])
        let other = Session()
        await other.openGroup(group)
        XCTAssertFalse(other.waitingForKey)
        for item in other.items { let data = await other.content(item); XCTAssertNotNil(data.flatMap(UIImage.init(data:)), "versión \(item.keyVersion ?? 0)") }

        // Anular la invitación da otra.
        await ana.showInviteCode()
        let before = try XCTUnwrap(ana.inviteCode)
        await ana.revokeInvite()
        XCTAssertNotNil(ana.inviteCode); XCTAssertNotEqual(ana.inviteCode, before)
        ana.closeGroup()
        ana.joinCode = before; await ana.join()
        XCTAssertEqual(ana.error, s("join_err_unknown")); XCTAssertEqual(ana.joinCode, before)

        // Entrar en el grupo de Lucía pegando el mensaje entero, denunciarla y bloquearla.
        let lucias = try await control("grupo?nombre=De Lucía")
        let theirs = try XCTUnwrap(lucias["codigo"] as? String)
        ana.joinCode = inviteMessage(theirs, expiresAt: nil)
        await ana.join()
        XCTAssertNil(ana.error); XCTAssertNotNil(ana.currentVaultId); XCTAssertFalse(ana.waitingForKey); XCTAssertEqual(ana.joinCode, "")
        let sent = await ana.report(itemId: nil, userId: lucia.userId, reason: .harassment, details: " prueba ")
        XCTAssertTrue(sent)
        await ana.blockMember(lucia.userId)
        XCTAssertNil(ana.error); XCTAssertEqual(ana.members.count, 1); XCTAssertEqual(ana.vault?.keyVersion, 1)
        await ana.showBlocked()
        XCTAssertEqual(ana.blocked?.map(\.userId), [lucia.userId])
        await ana.unblock(lucia.userId)
        XCTAssertEqual(ana.blocked, [])
        state = try await control("estado?email=\(email)")
        let reports = try XCTUnwrap(state["denuncias"] as? [[String: Any]])
        XCTAssertEqual(reports.first?["reason"] as? String, "harassment"); XCTAssertEqual(reports.first?["details"] as? String, "prueba")
        await ana.leaveGroup(deletePhotos: true)
        XCTAssertNil(ana.currentVaultId); XCTAssertEqual(ana.vaults.map(\.id), [group])

        // Sesión caducada con varias llamadas a la vez: se renueva una vez y nadie se queda fuera.
        try Keychain.write("caducado", .access)
        let stale = Session()
        async let a: Void = stale.openGroup(group)
        async let b: Void = stale.showBlocked()
        async let c: Void = stale.renewRecoveryCode()
        _ = await (a, b, c)
        XCTAssertTrue(stale.loggedIn); XCTAssertNil(stale.error); XCTAssertEqual(stale.items.count, 2); XCTAssertEqual(stale.blocked, [])
        XCTAssertNotEqual(try Keychain.read(.access), "caducado")

        // Teléfono nuevo: sin la clave se pide el código, y con él se vuelve a ver todo.
        let newCode = try XCTUnwrap(stale.recoveryCode)
        XCTAssertNotEqual(newCode, firstCode)
        stale.recoverySaved()
        await stale.logout()
        XCTAssertFalse(stale.loggedIn); XCTAssertNil(try Keychain.read(.access))
        count = try await keys(); XCTAssertEqual(count, 0)
        XCTAssertFalse(stale.newsOn); XCTAssertNil(try Keychain.read(.news))
        try Keychain.write(nil, .privateKey)
        let phone = Session()
        await phone.login(email: email, password: "otra-cosa-1")
        XCTAssertEqual(phone.error, s("login_err_credentials"))
        await phone.login(email: email, password: password)
        await phone.refresh()
        XCTAssertTrue(phone.needsRecovery)
        await phone.restore("nada"); XCTAssertEqual(phone.error, s("err_recovery_invalid"))
        await phone.restore(firstCode); XCTAssertEqual(phone.error, s("err_recovery_mismatch"))
        await phone.restore(newCode.lowercased())
        XCTAssertNil(phone.error); XCTAssertFalse(phone.needsRecovery)
        await phone.openGroup(group)
        XCTAssertFalse(phone.waitingForKey)
        for item in phone.items { let data = await phone.content(item); XCTAssertNotNil(data) }

        // Borrar la cuenta
        await phone.deleteAccount()
        XCTAssertFalse(phone.loggedIn); XCTAssertNil(phone.error)
        state = try await control("estado?email=\(email)")
        XCTAssertEqual(state["existe"] as? Bool, false); XCTAssertEqual(state["fotosSuyas"] as? Int, 0)
    }
}
