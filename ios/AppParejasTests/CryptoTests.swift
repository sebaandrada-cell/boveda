// CryptoTests.swift — Valida el cripto de fotos contra los vectores de docs/E2EE-SPEC.md.
// (Sealed-box y recuperación se validan además en el backend de referencia: `npm test`.)

import XCTest
import CryptoKit
@testable import AppParejas

final class CryptoTests: XCTestCase {

    private func hex(_ s: String) -> Data {
        var d = Data(); var i = s.startIndex
        while i < s.endIndex {
            let j = s.index(i, offsetBy: 2)
            d.append(UInt8(s[i..<j], radix: 16)!); i = j
        }
        return d
    }

    // Vector de foto del spec: descifrar debe dar "foto-demo".
    func testDecryptPhotoVector() throws {
        let dek = SymmetricKey(data: hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"))
        let blob = hex("000000000000000000000000a6595d1c67f64219a7b1455721d62452ad9d46c1f579866cfe")
        let plain = try E2EE.decryptPhoto(blob, dek: dek)
        XCTAssertEqual(String(data: plain, encoding: .utf8), "foto-demo")
    }

    // Roundtrip: cifrar y descifrar una foto con la misma DEK.
    func testPhotoRoundtrip() throws {
        let dek = E2EE.newDEK()
        let original = Data("una foto íntima de prueba 📷".utf8)
        let blob = try E2EE.encryptPhoto(original, dek: dek)
        // Formato: iv(12) | tag(16) | ct
        XCTAssertGreaterThan(blob.count, 28)
        XCTAssertEqual(try E2EE.decryptPhoto(blob, dek: dek), original)
    }

    // Recuperación: envolver y restaurar la clave privada con el mismo secreto.
    func testRecoveryRoundtrip() throws {
        let secret = E2EE.newRecoverySecret()
        let pubBefore = E2EE.myPublicKeyB64()
        let wrapped = try E2EE.wrapPrivateKey(with: secret)
        try E2EE.restorePrivateKey(wrappedB64: wrapped, secret: secret)
        XCTAssertEqual(E2EE.myPublicKeyB64(), pubBefore)   // misma identidad tras restaurar
    }
}
