// AppParejasApp.swift — Entrada de la app, qué pantalla toca y la cortina que tapa todo al salir.

import SwiftUI

@main
struct AppParejasApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var session = Session()
    @State private var curtain = Curtain()

    var body: some Scene {
        WindowGroup {
            // Las pruebas unitarias corren dentro de la app: sin esto las dos usarían la misma sesión a la vez.
            if NSClassFromString("XCTestCase") == nil {
                RootView()
                    .environment(session)
                    .background { SceneFinder { curtain.attach(to: $0, session: session) } }
                    .onChange(of: session.unlocked) { curtain.update() }
                    .tint(Theme.primary)
            }
        }
    }
}

struct RootView: View {
    @Environment(Session.self) private var session
    var body: some View {
        Group {
            if !session.loggedIn {
                if session.pendingVerifyEmail != nil { VerifyView() }
                else if session.pendingResetEmail != nil { ResetView() }
                else { WelcomeView() }
            }
            // Al bloquearse se cierra lo que hubiera abierto, y las fotos vuelven a estar tapadas. «Desbloquear» sale en la cortina.
            else if !session.unlocked { Theme.background.ignoresSafeArea() }
            else if !session.termsOk { TermsView() }
            else if session.needsRecovery { RestoreView() }
            else if let code = session.recoveryCode, !session.recoverySnoozed { RecoveryCodeView(code: code) }
            else if session.currentVaultId == nil { GroupsView() }
            else if session.vault == nil {
                VStack(spacing: 12) {
                    ProgressView()
                    TextAction(s("back_to_groups")) { session.closeGroup() }
                }.frame(maxWidth: .infinity, maxHeight: .infinity).screen()
            }
            else if session.vault?.status == "pending_destroy" { PendingDestroyView() }
            // En un teléfono sin código el bloqueo se quita en el acto y esta pantalla no llegaría a cerrarse: se rehace siempre.
            else { VaultView().id(session.locks) }
        }
        .task(id: session.loggedIn) {
            while !NewsAlerts.visible, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(300)) }
            await session.refresh()
        }
    }
}

// MARK: - Cortina
/// Una ventana por encima de todo, también de las hojas y del visor. Se pone antes de que iOS haga la imagen que sale en el
/// selector de apps, y ahí mismo se pide desbloquear.
@MainActor @Observable
final class Curtain {
    private(set) var active = true
    @ObservationIgnored private var window: UIWindow?
    @ObservationIgnored private var session: Session?

    func attach(to scene: UIWindowScene, session: Session) {
        guard window == nil else { return }
        self.session = session
        let host = UIHostingController(rootView: CurtainView(curtain: self).environment(session).tint(Theme.primary))
        let w = UIWindow(windowScene: scene)
        w.windowLevel = .alert + 1; w.rootViewController = host
        window = w
        for (name, action) in [(UIScene.willDeactivateNotification, { (c: Curtain) in c.active = false }),
                               (UIScene.didActivateNotification, { c in c.active = true; NewsAlerts.clear() }),
                               (UIScene.didEnterBackgroundNotification, { c in c.session?.onBackground() }),
                               (UIScene.willEnterForegroundNotification, { c in c.session?.onForeground() })] {
            NotificationCenter.default.addObserver(forName: name, object: scene, queue: nil) { [weak self] _ in
                MainActor.assumeIsolated { if let self { action(self); self.update() } }
            }
        }
        update()
    }
    func update() {
        let show = !active || session?.unlocked == false
        if show { window?.windowScene?.windows.forEach { $0.endEditing(true) } }
        window?.isHidden = !show
    }
}

private struct CurtainView: View {
    let curtain: Curtain
    @Environment(Session.self) private var session
    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            if !session.unlocked { UnlockView() } else { VaultMark(size: 44) }
        }
    }
}

/// Da la escena en la que está la vista.
private struct SceneFinder: UIViewRepresentable {
    let found: (UIWindowScene) -> Void
    final class Finder: UIView {
        var found: ((UIWindowScene) -> Void)?
        override func didMoveToWindow() { super.didMoveToWindow(); if let s = window?.windowScene { found?(s) } }
    }
    func makeUIView(context: Context) -> Finder { let f = Finder(); f.found = found; f.isUserInteractionEnabled = false; return f }
    func updateUIView(_ v: Finder, context: Context) {}
}
