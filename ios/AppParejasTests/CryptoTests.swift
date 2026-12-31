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

    // Código de recuperación: los mismos vectores que Android y docs/E2EE-SPEC.md.
    func testRecoveryText() {
        let seq = hex("000102030405060708090a0b0c0d0e0f")
        XCTAssertEqual(E2EE.recoveryText(seq), "000G-40R4-0M30-E209-185G-R38E-1W")
        for typed in ["000G-40R4-0M30-E209-185G-R38E-1W", " 000g40r40m30e209185gr38e1w\n", "AAECAwQFBgcICQoLDA0ODw==", "AAECAwQFBgcICQoLDA0ODw"] {
            XCTAssertEqual(E2EE.recoverySecret(from: typed), seq, typed)
        }
        for bad in ["", "000G-40R4", "000G-40R4-0M30-E209-185G-R38E-1X", "AAECAwQFBgcICQoLDA0O"] {
            XCTAssertNil(E2EE.recoverySecret(from: bad), bad)
        }
    }

    // Recuperación: envolver y restaurar la clave privada con el mismo secreto.
    func testRecoveryRoundtrip() throws {
        let secret = E2EE.newRecoverySecret()
        let pubBefore = try E2EE.myPublicKeyB64()
        let wrapped = try E2EE.wrapPrivateKey(with: secret)
        try E2EE.restorePrivateKey(wrappedB64: wrapped, secret: secret)
        XCTAssertEqual(try E2EE.myPublicKeyB64(), pubBefore)   // misma identidad tras restaurar
    }

    // El código de otra cuenta no abre la copia ni cambia la clave de este teléfono.
    func testRecoveryWithTheWrongCodeChangesNothing() throws {
        let before = try E2EE.myPublicKeyB64(), wrapped = try E2EE.wrapPrivateKey(with: E2EE.newRecoverySecret())
        let other = E2EE.newRecoverySecret()
        XCTAssertFalse(E2EE.opensRecovery(wrapped, secret: other))
        XCTAssertThrowsError(try E2EE.restorePrivateKey(wrappedB64: wrapped, secret: other))
        XCTAssertEqual(try E2EE.myPublicKeyB64(), before)
    }

    // Clave del grupo sellada para mí. Un sobre dañado o cortado falla, no da otra clave.
    func testNoSellaParaUnaClavePublicaDeOrdenBajo() {
        XCTAssertThrowsError(try E2EE.seal(dek: E2EE.newDEK(), toPublicKeyB64: Data(count: 32).base64EncodedString()))
        XCTAssertThrowsError(try E2EE.seal(dek: E2EE.newDEK(), toPublicKeyB64: Data(count: 31).base64EncodedString()))
    }

    func testSealedBox() throws {
        let dek = E2EE.newDEK(), sealed = try E2EE.seal(dek: dek, toPublicKeyB64: E2EE.myPublicKeyB64())
        XCTAssertEqual(try E2EE.open(sealedB64: sealed), dek)
        var raw = Data(base64Encoded: sealed)!
        raw[raw.count - 1] ^= 1
        XCTAssertThrowsError(try E2EE.open(sealedB64: raw.base64EncodedString()))
        XCTAssertThrowsError(try E2EE.open(sealedB64: raw.prefix(40).base64EncodedString()))
    }
}
