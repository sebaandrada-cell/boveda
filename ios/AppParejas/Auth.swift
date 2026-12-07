// Auth.swift — Sign in with Apple / Google y desbloqueo biométrico (Face ID / Touch ID).

import SwiftUI
import AuthenticationServices
import LocalAuthentication

// MARK: - Botones de SSO (para la pantalla de inicio)
struct SSOButtons: View {
    @EnvironmentObject var session: Session

    var body: some View {
        VStack(spacing: 10) {
            // Sign in with Apple — nativo, sin SDK externo. Pide solo el email.
            SignInWithAppleButton(.continue,
                onRequest: { req in req.requestedScopes = [.email] },
                onCompletion: { result in
                    if case .success(let auth) = result,
                       let cred = auth.credential as? ASAuthorizationAppleIDCredential,
                       let data = cred.identityToken, let token = String(data: data, encoding: .utf8) {
                        Task { await session.ssoLogin(provider: "apple", idToken: token) }
                    }
                })
                .signInWithAppleButtonStyle(.white)
                .frame(height: 46)

            // Continuar con Google — requiere el paquete GoogleSignIn (SPM) y un Client ID configurado.
            // Al obtener el idToken: Task { await session.ssoLogin(provider: "google", idToken: idToken) }
            Button { GoogleSignInHelper.signIn { token in
                if let token { Task { await session.ssoLogin(provider: "google", idToken: token) } }
            } } label: {
                HStack { Image(systemName: "g.circle.fill"); Text("Continuar con Google") }
                    .frame(maxWidth: .infinity).frame(height: 46)
                    .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 8))
            }
        }
    }
}

// Placeholder de Google Sign-In. Reemplazar el cuerpo cuando se agregue el paquete `GoogleSignIn`
// (Swift Package Manager) y se configure el Client ID en Info.plist (ver docs/SSO.md):
//   GIDSignIn.sharedInstance.signIn(withPresenting: rootVC) { result, _ in
//     completion(result?.user.idToken?.tokenString)
//   }
enum GoogleSignInHelper {
    static func signIn(completion: @escaping (String?) -> Void) {
        // TODO: integrar GoogleSignIn SDK. Por ahora no hace nada (botón presente para la UI).
        completion(nil)
    }
}

// MARK: - Pedir fecha de nacimiento tras SSO de un usuario nuevo
struct SSOBirthdateSheet: View {
    @EnvironmentObject var session: Session
    @State private var birthDate = Calendar.current.date(byAdding: .year, value: -18, to: Date()) ?? Date()
    private var isAdult: Bool { (Calendar.current.dateComponents([.year], from: birthDate, to: Date()).year ?? 0) >= 18 }
    private var s: String { let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; f.timeZone = TimeZone(identifier: "UTC"); return f.string(from: birthDate) }
    var body: some View {
        VStack(spacing: 16) {
            Text("Una última cosa").font(.title2.bold())
            Text("Confirmá tu fecha de nacimiento. El servicio es solo para mayores de 18.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            DatePicker("Fecha de nacimiento", selection: $birthDate, in: ...Date(), displayedComponents: .date).labelsHidden()
            Button("Continuar") { Task { await session.completeSSO(birthDate: s) } }
                .buttonStyle(.borderedProminent).disabled(!isAdult)
        }.padding()
    }
}

// MARK: - Desbloqueo biométrico (candado local)
@MainActor
final class BiometricLock: ObservableObject {
    @Published var unlocked = false
    func authenticate() {
        let ctx = LAContext()
        var err: NSError?
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &err) else { unlocked = true; return } // sin biometría → no bloquear
        ctx.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Desbloqueá BÃ³veda") { ok, _ in
            DispatchQueue.main.async { self.unlocked = ok }
        }
    }
}

struct BiometricGate: View {
    @ObservedObject var lock: BiometricLock
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "faceid").font(.system(size: 52)).foregroundStyle(.blue)
            Text("BÃ³veda").font(.title2.bold())
            Text("Desbloqueá con Face ID / Touch ID").foregroundStyle(.secondary)
            Button("Desbloquear") { lock.authenticate() }.buttonStyle(.borderedProminent)
        }.onAppear { lock.authenticate() }
    }
}
