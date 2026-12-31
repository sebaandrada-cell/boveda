// RecorridoTests.swift — La app como la usaría una persona, contra el servidor de pruebas, con una captura de cada pantalla.
// Solo corre con BOVEDA_CAPTURAS=/carpeta. El simulador comparte disco con el Mac, así que las capturas se escriben ahí.

import XCTest

final class RecorridoTests: XCTestCase {
    private var app: XCUIApplication!
    private var folder = ""
    private var shots = 0

    override func setUpWithError() throws {
        folder = ProcessInfo.processInfo.environment["BOVEDA_CAPTURAS"] ?? ""
        try XCTSkipIf(folder.isEmpty, "sin servidor de pruebas")
        continueAfterFailure = false
    }
    override func tearDown() {
        guard !folder.isEmpty else { return }
        shot("final")
        if (testRun?.failureCount ?? 0) > 0 { print(app.debugDescription) }      // qué había en pantalla y dónde
    }

    private func open(_ language: String) {
        app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(\(language))", "-AppleLocale", language == "es" ? "es_ES" : "en_GB", "-mirar_al_salir", "YES"]
        app.launch()
    }
    private func shot(_ name: String) {
        shots += 1
        let png = XCUIScreen.main.screenshot().pngRepresentation
        try? png.write(to: URL(fileURLWithPath: folder + String(format: "/%02d-", shots) + name + ".png"))
    }
    private func control(_ path: String) -> [String: Any] {
        let url = URL(string: "http://localhost:3001/" + path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed)!)!
        var out: [String: Any] = [:]
        let done = expectation(description: path)
        URLSession.shared.dataTask(with: url) { d, _, _ in
            if let d { out = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] ?? [:] }
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 40)
        return out
    }
    private func button(_ name: String, _ wait: TimeInterval = 15) -> XCUIElement {
        let b = app.buttons[name].firstMatch
        XCTAssertTrue(b.waitForExistence(timeout: wait), "no está el botón «\(name)»")
        return b
    }
    private func tap(_ name: String) { button(name).tap() }
    /// El que está a la vista: el visor puede tener preparadas también las fotos de al lado.
    private func tapVisible(_ name: String) {
        _ = button(name)
        // Por el marco y no con isHittable, que da error con lo que queda fuera de la pantalla.
        let screen = app.windows.firstMatch.frame
        let found = app.buttons.matching(NSPredicate(format: "label == %@", name)).allElementsBoundByIndex.first {
            !$0.frame.isEmpty && screen.contains(CGPoint(x: $0.frame.midX, y: $0.frame.midY))
        }
        XCTAssertNotNil(found, "«\(name)» no está a la vista"); if let found { touch(found) }
    }
    /// Lo del selector de fotos es de otro proceso y no se deja tocar por su nombre: se toca donde está.
    private func touch(_ e: XCUIElement) { e.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
    private func see(_ text: String, _ wait: TimeInterval = 15) {
        XCTAssertTrue(app.staticTexts[text].firstMatch.waitForExistence(timeout: wait), "no se ve «\(text)»")
    }
    private func type(_ field: String, _ text: String) {
        let f = app.textFields[field].firstMatch
        XCTAssertTrue(f.waitForExistence(timeout: 10), "no está el campo «\(field)»")
        f.tap()
        if !app.keyboards.firstMatch.waitForExistence(timeout: 20) { f.tap(); _ = app.keyboards.firstMatch.waitForExistence(timeout: 20) }
        f.typeText(text)
    }

    /// La app pide el código del iPhone al abrirla y al volver tras un rato. En el simulador vale cualquiera. La pantalla es del sistema.
    private func unlock(_ name: String) {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let field = system.secureTextFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 30), "no pide el código del iPhone"); shot(name)
        field.tap(); field.typeText("1234\n")
    }

    /// Activar los avisos, recibir uno con la app fuera de la pantalla y ver el grupo marcado hasta abrirlo.
    private func news() {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        func group(_ news: Bool) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: news ? "label CONTAINS 'Nosotros' AND label CONTAINS 'Novedades'" : "label CONTAINS 'Nosotros'")).firstMatch
        }
        tap("Grupos"); see("Tus grupos")
        tap("Más opciones"); tap("Avisos"); sleep(1); shot("avisos"); tap("Activar")
        let allow = system.buttons.matching(NSPredicate(format: "label IN {'Allow', 'Permitir'}")).firstMatch
        XCTAssertTrue(allow.waitForExistence(timeout: 20), "no pide permiso para avisar"); shot("permiso para avisar"); allow.tap()
        sleep(3)
        XCTAssertFalse(group(true).exists, "marca novedades sin haberlas")
        XCUIDevice.shared.press(.home); _ = control("novedad")
        let notice = system.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Hay novedades'")).firstMatch
        XCTAssertTrue(notice.waitForExistence(timeout: 28), "no llega el aviso"); shot("aviso")
        for name in ["Lucía", "Nosotros"] { XCTAssertFalse(notice.label.contains(name), "el aviso dice de más: \(notice.label)") }
        touch(notice)
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10), "el aviso no abre la app")
        if system.secureTextFields.firstMatch.waitForExistence(timeout: 4) { unlock("bloqueada tras el aviso") }
        XCTAssertTrue(group(true).waitForExistence(timeout: 20), "la lista no marca el grupo"); shot("lista con novedades")
        group(false).tap(); _ = button("Hacer foto"); sleep(4)
        tap("Grupos"); see("Tus grupos"); sleep(2)
        XCTAssertFalse(group(true).exists, "el grupo sigue marcado tras abrirlo")
        group(false).tap(); _ = button("Hacer foto")
    }

    func testRecorrido() {
        open("es")
        see("Bóveda"); shot("bienvenida")
        tap("Crear cuenta con correo")
        type("Tu nombre", "Ana"); type("Correo", "ana@example.com")
        tap("Mostrar")                                   // el simulador tapa el campo oculto con su sugerencia de contraseña
        type("Contraseña", "ejemplo-1234\n")          // «intro» cierra el teclado
        tap("Fecha de nacimiento"); tap("Aceptar")
        shot("crear cuenta")
        tap("Crear cuenta")
        // Con la máquina cargada, la primera petición puede pasar de los 20 s que espera la app. Se vuelve a tocar, como haría
        // cualquiera: la cuenta a medias no debe estorbar.
        if !app.staticTexts["Verifica tu correo"].firstMatch.waitForExistence(timeout: 30) { shot("sin respuesta"); tap("Crear cuenta") }
        see("Verifica tu correo", 30)
        let code = control("correo?para=ana@example.com")["codigo"] as? String ?? ""
        type("Código", code); shot("verificar")
        tap("Verificar")
        see("Términos de uso"); shot("terminos"); tap("Acepto")
        see("Guarda tu código de recuperación", 30); shot("codigo de recuperacion")
        tap("Recordármelo mañana")
        see("Tus grupos"); shot("grupos vacios")
        tap("Tengo una invitación"); sleep(1); shot("tengo una invitacion"); tap("Cancelar")
        tap("Nuevo grupo")
        type("Nombre del grupo (pareja, familia, equipo…)", "Nosotros"); tap("Crear grupo")
        see("¿Con quién lo compartes?", 30); shot("grupo de una persona")
        tap("Enseñar QR o código")
        let invite = app.staticTexts["invitacion"]
        XCTAssertTrue(invite.waitForExistence(timeout: 20)); shot("invitar")
        let entered = control("entra?codigo=" + invite.label.filter { !$0.isWhitespace })
        XCTAssertNotNil(entered["itemId"])
        _ = control("sube")
        app.swipeDown(velocity: .fast)
        let new = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Foto nueva'"))
        XCTAssertTrue(new.firstMatch.waitForExistence(timeout: 20)); shot("fotos nuevas")

        // Subir desde la galería
        tap("Galería")
        let picks = app.scrollViews.images.matching(NSPredicate(format: "identifier BEGINSWITH 'PXGGridLayout'"))
        XCTAssertTrue(picks.firstMatch.waitForExistence(timeout: 30)); sleep(2)
        touch(picks.element(boundBy: 0)); touch(picks.element(boundBy: 1)); sleep(1); shot("elegir fotos")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.153)).tap()      // la marca de arriba a la derecha
        let mine = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Foto tapada. Tú'"))
        XCTAssertTrue(mine.element(boundBy: 1).waitForExistence(timeout: 60)); shot("fotos subidas")

        // Ver una foto nueva: tapada, destapada y ampliada
        new.firstMatch.tap()
        _ = button("Ver foto"); sleep(1); shot("visor tapada")
        tapVisible("Ver foto")
        let photo = app.images["Foto compartida"].firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: 20)); shot("visor destapada")
        app.swipeLeft(); sleep(1); shot("visor siguiente")
        tapVisible("Cerrar")

        tap("Mostrar todas las fotos"); sleep(1); shot("aviso destapar"); tap("Mostrar")
        sleep(3); shot("fotos destapadas")

        // Volver tras un rato fuera las tapa otra vez
        XCUIDevice.shared.press(.home); sleep(35); app.activate()
        unlock("bloqueada")
        XCTAssertTrue(button("Mostrar todas las fotos", 20).exists); shot("al volver")

        news()

        tap("Más opciones"); sleep(1); shot("menu"); tap("Ajustes")
        see("Integrantes"); shot("ajustes")
        app.swipeUp(); shot("ajustes abajo")
        tap("Denunciar"); see("Denunciar a Lucía"); tap("Aparece un menor"); sleep(1); shot("denunciar"); tap("Cancelar")
        tap("Sacar"); sleep(1); shot("sacar"); app.alerts.buttons["Sacar"].tap()
        sleep(3); shot("ajustes tras sacar")
        for _ in 0..<3 { app.swipeDown(velocity: .fast) }        // sube al principio y cierra la hoja
        see("Sacaste a Lucía del grupo.", 20); shot("tras sacar")
        app.terminate()

        // En inglés
        open("en")
        unlock("bloqueada en ingles")
        see("Your groups", 30); shot("grupos en ingles")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Nosotros'")).firstMatch.tap()
        XCTAssertTrue(button("More options").exists); sleep(3); shot("grupo en ingles")
        tap("More options"); tap("Settings"); sleep(1); shot("ajustes en ingles")
    }
}
