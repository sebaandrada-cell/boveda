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

    func testNuncaMeListaAMiMismo() {
        let members = [Member(userId: "yo", publicKey: "PUB_YO", hasKey: false)]
        XCTAssertEqual(KeyShare.pending(me: "yo", members: members), [])
    }
}
