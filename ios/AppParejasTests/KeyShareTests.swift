// KeyShareTests.swift — La clave del grupo no se reparte sola: solo se listan quienes la esperan.

import XCTest
@testable import AppParejas

final class KeyShareTests: XCTestCase {
    func testListaSoloAQuienEsperaLaClave() {
        let members = [
            Member(userId: "yo", publicKey: "PUB_YO", hasKey: true),
            Member(userId: "ana", publicKey: "PUB_ANA", hasKey: true),
            Member(userId: "nuevo", publicKey: "PUB_NUEVO", hasKey: false),
            Member(userId: "sin-clave-publica", publicKey: nil, hasKey: false),
        ]
        XCTAssertEqual(KeyShare.pending(me: "yo", members: members), ["nuevo"])
    }

    func testRecuerdaLaPrimeraClaveYNoLaCambia() {
        let primero = KeyPins.learn([:], members: [Member(userId: "yo", publicKey: "PUB_YO", hasKey: true),
                                                    Member(userId: "ana", publicKey: "PUB_ANA", hasKey: true),
                                                    Member(userId: "beto", publicKey: nil, hasKey: false)], me: "yo")
        XCTAssertEqual(primero, ["ana": "PUB_ANA"])
        let despues = KeyPins.learn(primero, members: [Member(userId: "ana", publicKey: "OTRA", hasKey: true),
                                                        Member(userId: "beto", publicKey: "PUB_BETO", hasKey: false)], me: "yo")
        XCTAssertEqual(despues, ["ana": "PUB_ANA", "beto": "PUB_BETO"])
    }

    func testAvisaSoloSiLaClaveNoEsLaRecordada() {
        let members = [Member(userId: "yo", publicKey: "CUALQUIERA", hasKey: true), Member(userId: "ana", publicKey: "OTRA", hasKey: true),
                       Member(userId: "beto", publicKey: "PUB_BETO", hasKey: true), Member(userId: "nuevo", publicKey: "PUB_NUEVO", hasKey: false)]
        XCTAssertEqual(KeyPins.changed(["ana": "PUB_ANA", "beto": "PUB_BETO"], members: members, me: "yo"), ["ana"])
        XCTAssertEqual(KeyPins.changed([:], members: members, me: "yo"), [])
    }

    func testQuienTieneLaClave() {
        func m(_ id: String, _ has: Bool) -> Member { Member(userId: id, publicKey: "PUB", hasKey: has) }
        XCTAssertEqual(KeyHolders.of(me: "yo", members: [m("yo", false), m("ana", false)]), .nobody)
        XCTAssertEqual(KeyHolders.of(me: "yo", members: [m("yo", true), m("ana", false)]), .onlyMe)
        XCTAssertEqual(KeyHolders.of(me: "yo", members: [m("yo", true), m("ana", true)]), .others)
        XCTAssertEqual(KeyHolders.of(me: "yo", members: [m("yo", true)]), .others)
        XCTAssertEqual(KeyHolders.of(me: "yo", members: []), .others)
    }

    func testNuncaMeListaAMiMismo() {
        let members = [Member(userId: "yo", publicKey: "PUB_YO", hasKey: false)]
        XCTAssertEqual(KeyShare.pending(me: "yo", members: members), [])
    }
}
