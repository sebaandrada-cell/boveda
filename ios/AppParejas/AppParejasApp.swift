// AppParejasApp.swift — Punto de entrada de la app iOS.
// Maneja el estado de sesion y oculta el contenido cuando la app pasa a segundo plano
// (para que no aparezca en el conmutador de apps).

import SwiftUI

@main
struct AppParejasApp: App {
    @StateObject private var session = Session()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ZStack {
                RootView()
                    .environmentObject(session)
                // Tapa el contenido sensible cuando la app no esta activa.
                if scenePhase != .active {
                    PrivacyCurtain()
                }
            }
            .preferredColorScheme(.dark)
        }
    }
}

/// Cortina que cubre la pantalla en segundo plano (evita previews sensibles).
struct PrivacyCurtain: View {
    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VStack(spacing: 12) {
                Image(systemName: "lock.fill").font(.largeTitle)
                Text("BÃ³veda").font(.headline)
            }.foregroundColor(.white.opacity(0.7))
        }
    }
}

struct RootView: View {
    @EnvironmentObject var session: Session
    @StateObject private var lock = BiometricLock()
    var body: some View {
        Group {
            if session.token != nil && !lock.unlocked {
                BiometricGate(lock: lock)  // al reabrir la app con sesión: desbloquear con Face/Touch ID
            } else if session.token == nil && session.pendingVerifyEmail != nil {
                VerifyView()
            } else if session.token == nil && session.pendingPasswordResetEmail != nil {
                PasswordResetView()
            } else if session.token == nil {
                OnboardingView()           // registro/login + verificacion de edad
            } else if session.ssoNeedsBirthdate {
                SSOBirthdateSheet()        // SSO de usuario nuevo: confirmar 18+
            } else if session.needsRecovery {
                RestoreView()              // dispositivo nuevo: ingresar frase de recuperacion
            } else if let phrase = session.recoveryPhraseToShow {
                RecoveryPhraseView(phrase: phrase)  // mostrar frase una vez
            } else if session.currentVaultId == nil {
                GroupsView()               // lista de grupos / crear / unirse
            } else if session.vault == nil {
                ProgressView("Cargando grupo…")
            } else if session.vault?.status == "pending_destroy" {
                PendingDestroyView()       // countdown de borrado (ventana de gracia)
            } else if (session.vault?.memberCount ?? 0) < 2 {
                InviteView()               // grupo de 1: mostrar codigo para sumar gente
            } else {
                VaultView()                // flujo principal del grupo
            }
        }
        .task { await session.refresh() }
        // Login activo (token nil → valor): no re-pedir biometría; el gate solo aplica al reabrir.
        .onChange(of: session.token) { _, newValue in if newValue != nil { lock.unlocked = true } }
    }
}
