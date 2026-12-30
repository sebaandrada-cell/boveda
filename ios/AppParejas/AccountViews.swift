// AccountViews.swift — Pantallas de la cuenta: bienvenida, crear, entrar, códigos por correo, términos, código de
// recuperación y desbloqueo.

import SwiftUI
import LocalAuthentication

// MARK: - Entrada
struct WelcomeView: View {
    private enum Step { case welcome, register, login }
    @Environment(Session.self) private var session
    @State private var step = Step.welcome
    @State private var name = ""
    @State private var email = ""
    @State private var password = ""
    @State private var birth: Date?

    var body: some View {
        switch step {
        case .welcome: welcome
        case .register: register
        case .login: login
        }
    }
    private func go(_ to: Step) { session.error = nil; session.info = nil; step = to }

    private var welcome: some View {
        VStack(spacing: 0) {
            Spacer()
            Logo(size: 156)
            Text(s("app_name")).font(.largeTitle.weight(.heavy)).padding(.top, 8).accessibilityAddTraits(.isHeader)
            Text(s("welcome_tagline")).foregroundStyle(Theme.secondary).multilineTextAlignment(.center).padding(.top, 12)
            Spacer()
            messages
            Button(s("create_with_email")) { go(.register) }.buttonStyle(.main)
            TextAction(s("have_account")) { go(.login) }.padding(.top, 6)
            Text(s("adults_only")).font(.caption).foregroundStyle(Theme.secondary)
        }
        .padding(.horizontal, 24).padding(.vertical, 16).screen()
    }

    private var register: some View {
        FormScreen(title: s("create_account_title"), text: s("create_account_hint"), onBack: { go(.welcome) }) {
            Labeled(s("field_name")) {
                TextField("", text: $name).textContentType(.givenName).accessibilityLabel(s("field_name")).field()
                    .onChange(of: name) { _, v in if v.count > Names.max { name = String(v.prefix(Names.max)) } }
            }
            emailField
            PasswordField(label: s("field_password"), text: $password, new: true)
            BirthField(date: $birth)
        } actions: {
            messages
            AsyncButton(s("btn_create")) {
                if let birth { await session.register(name: name, email: cleanEmail, password: password, birthDate: Birth.iso(birth)) }
            }
            .disabled(Names.clean(name).isEmpty || cleanEmail.isEmpty || password.count < 8 || birth == nil)
            TextAction(s("have_account")) { go(.login) }
        }
    }

    private var login: some View {
        FormScreen(title: s("login_title"), onBack: { go(.welcome) }) {
            emailField
            PasswordField(label: s("field_password"), text: $password)
            TextAction(s("forgot_password")) {
                if cleanEmail.isEmpty { session.error = s("enter_email_recover") } else { Task { await session.requestPasswordReset(cleanEmail) } }
            }.padding(.top, 4).padding(.leading, -8)
            Text(s("login_google_hint")).font(.footnote).foregroundStyle(Theme.secondary)
        } actions: {
            messages
            AsyncButton(s("btn_login")) { await session.login(email: cleanEmail, password: password) }
                .disabled(cleanEmail.isEmpty || password.isEmpty)
            TextAction(s("need_account")) { go(.register) }
        }
    }

    private var cleanEmail: String { email.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var emailField: some View {
        Labeled(s("field_email")) {
            TextField("", text: $email).keyboardType(.emailAddress).textContentType(.username).textInputAutocapitalization(.never)
                .autocorrectionDisabled().accessibilityLabel(s("field_email")).field()
        }
    }
    @ViewBuilder private var messages: some View {
        if let i = session.info { InfoText(i) }
        if let e = session.error { ErrorText(e) }
    }
}

/// Fecha de nacimiento. Empieza vacía: hay que elegirla a propósito.
struct BirthField: View {
    @Binding var date: Date?
    @State private var choosing = false
    @State private var draft = Calendar.current.date(byAdding: .year, value: -30, to: Date()) ?? Date()
    var body: some View {
        Labeled(s("birth_label")) {
            Button { draft = date ?? draft; choosing = true } label: {
                Text(date?.formatted(date: .long, time: .omitted) ?? s("birth_choose"))
                    .foregroundStyle(date == nil ? Theme.secondary : Theme.onSurface).frame(maxWidth: .infinity, alignment: .leading).field()
            }
            .buttonStyle(.plain).accessibilityLabel(s("birth_label")).accessibilityValue(date?.formatted(date: .long, time: .omitted) ?? "")
            Text(s("adults_hint")).font(.caption).foregroundStyle(Theme.secondary)
        }
        .sheet(isPresented: $choosing) {
            VStack {
                Text(s("birth_label")).font(.headline)
                DatePicker(s("birth_label"), selection: $draft, in: ...Date(), displayedComponents: .date).datePickerStyle(.wheel).labelsHidden()
                Button(s("ok")) { date = draft; choosing = false }.buttonStyle(.main)
            }
            .padding(24).foregroundStyle(Theme.onSurface).presentationDetents([.height(380)]).presentationBackground(Theme.surface)
        }
    }
}

struct VerifyView: View {
    @Environment(Session.self) private var session
    @State private var code = ""
    var body: some View {
        FormScreen(title: s("verify_title"), text: s("verify_body", session.pendingVerifyEmail ?? ""), onBack: session.cancelCode) {
            Text(s("verify_spam_hint")).font(.footnote).foregroundStyle(Theme.secondary)
            CodeField(code: $code)
        } actions: {
            if let i = session.info { InfoText(i) }
            if let e = session.error { ErrorText(e) }
            AsyncButton(s("btn_verify")) { await session.verifyEmail(code) }.disabled(code.count < 6)
            TextAction(s("resend_code")) { Task { await session.resendVerify() } }
        }
    }
}

struct ResetView: View {
    @Environment(Session.self) private var session
    @State private var code = ""
    @State private var password = ""
    var body: some View {
        FormScreen(title: s("reset_title"), text: s("reset_body", session.pendingResetEmail ?? ""), onBack: session.cancelCode) {
            Text(s("verify_spam_hint")).font(.footnote).foregroundStyle(Theme.secondary)
            CodeField(code: $code)
            PasswordField(label: s("field_new_password"), text: $password, new: true)
        } actions: {
            if let e = session.error { ErrorText(e) }
            AsyncButton(s("btn_change_password")) { await session.confirmPasswordReset(code: code, newPassword: password) }
                .disabled(code.count < 6 || password.count < 8)
        }
    }
}

// MARK: - Términos
enum Pages {
    static var terms: URL { URL(string: API.baseURL + s("terms_path"))! }
    static var privacy: URL { URL(string: API.baseURL + s("privacy_path"))! }
}

/// Sale al entrar por primera vez y cada vez que cambian. Sin aceptarlos no se llega a los grupos.
struct TermsView: View {
    @Environment(Session.self) private var session
    @Environment(\.openURL) private var openURL
    var body: some View {
        FormScreen(title: s("terms_title"), text: s("terms_body"), logo: true) {
            ForEach(["terms_rule_age", "terms_rule_minors", "terms_rule_consent", "terms_rule_abuse", "terms_rule_report"], id: \.self) { Bullet(s($0)) }
            TextAction(s("terms_read")) { openURL(Pages.terms) }.padding(.top, 8).padding(.leading, -8)
            TextAction(s("privacy_read")) { openURL(Pages.privacy) }.padding(.leading, -8)
        } actions: {
            if let e = session.error { ErrorText(e) }
            Text(s("terms_agree_note")).font(.footnote).foregroundStyle(Theme.secondary).frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 6)
            AsyncButton(s("terms_accept")) { await session.acceptTerms() }
            TextAction(s("terms_decline")) { Task { await session.logout() } }
        }
    }
}

struct Bullet: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text("•").accessibilityHidden(true)
            Text(text)
        }.font(.subheadline).padding(.vertical, 5)
    }
}

// MARK: - Código de recuperación
/// Este teléfono no tiene la clave de la cuenta: se recupera con el código.
struct RestoreView: View {
    @Environment(Session.self) private var session
    @State private var code = ""
    @State private var confirmingDelete = false
    var body: some View {
        FormScreen(title: s("restore_title"), text: s("restore_body"), logo: true) {
            Labeled(s("field_recovery_code")) {
                TextField("", text: $code, axis: .vertical).textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .font(.body.monospaced()).accessibilityLabel(s("field_recovery_code")).field()
            }
        } actions: {
            if let e = session.error { ErrorText(e) }
            AsyncButton(s("btn_restore")) { await session.restore(code) }.disabled(code.allSatisfy(\.isWhitespace))
            TextAction(s("logout")) { Task { await session.logout() } }       // sin el código, al menos se puede entrar con otra cuenta
            TextAction(s("restore_no_code"), color: Theme.error) { confirmingDelete = true }
        }
        .alert(s("delete_title"), isPresented: $confirmingDelete) {
            Button(s("delete"), role: .destructive) { Task { await session.deleteAccount() } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("restore_no_code_text") + "\n\n" + s("delete_text")) }
    }
}

/// El código, recién creado o sin guardar todavía.
struct RecoveryCodeView: View {
    let code: String
    @Environment(Session.self) private var session
    var body: some View {
        FormScreen(title: s("recovery_title"), text: s("recovery_body"), logo: true) {
            Text(code).font(.title3.weight(.bold).monospaced()).multilineTextAlignment(.center).textSelection(.enabled).padding(18)
                .frame(maxWidth: .infinity).background(Theme.surface, in: .rect(cornerRadius: 18)).padding(.top, 8)
                .accessibilityIdentifier("codigo")
        } actions: {
            CopyButton(text: code)
            Button(s("recovery_written")) { session.recoverySaved() }.buttonStyle(.main).padding(.top, 6)
            TextAction(s("recovery_later"), color: Theme.secondary) { session.snoozeRecovery() }
        }
    }
}

// MARK: - Desbloqueo
/// Pide Face ID, Touch ID o el código del iPhone al abrir la app y al volver tras un rato fuera.
struct UnlockView: View {
    @Environment(Session.self) private var session
    @State private var asking = false
    var body: some View {
        VStack(spacing: 0) {
            Spacer()
            Logo(size: 125)
            Text(s("unlock_title", s("app_name"))).font(.title.weight(.heavy)).multilineTextAlignment(.center).padding(.top, 8)
            Text(s("unlock_body")).font(.subheadline).foregroundStyle(Theme.secondary).multilineTextAlignment(.center).padding(.top, 10)
            Spacer()
            Button(s("btn_unlock")) { ask() }.buttonStyle(.main)
        }
        .padding(.horizontal, 24).padding(.vertical, 16).screen()
        .onAppear(perform: ask)      // una vez: si la persona cancela, decide ella cuándo volver a intentarlo
    }
    private func ask() {
        guard !asking else { return }
        let ctx = LAContext()
        // Un teléfono sin código no protege nada tampoco fuera de la app: no se deja a la persona sin entrar.
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { session.unlocked = true; return }
        asking = true
        Task {
            if (try? await ctx.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: s("unlock_title", s("app_name")))) == true { session.unlocked = true }
            asking = false
        }
    }
}
