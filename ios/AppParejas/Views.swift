// Views.swift — Pantallas del flujo principal (SwiftUI).
// Onboarding (verificacion de edad) -> Pair -> Vault -> Viewer -> Settings (borrado).

import SwiftUI
import PhotosUI

// MARK: - Onboarding + verificacion de edad (requisito legal)
struct OnboardingView: View {
    @EnvironmentObject var session: Session
    @State private var mode: Mode = .register
    @State private var email = ""
    @State private var password = ""
    // Por defecto 18 años atrás, para que el picker arranque en una fecha válida.
    @State private var birthDate = Calendar.current.date(byAdding: .year, value: -18, to: Date()) ?? Date()

    enum Mode { case register, login }

    private var isAdult: Bool {
        (Calendar.current.dateComponents([.year], from: birthDate, to: Date()).year ?? 0) >= 18
    }
    private var birthString: String {
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; f.timeZone = TimeZone(identifier: "UTC")
        return f.string(from: birthDate)
    }

    var body: some View {
        VStack(spacing: 16) {
            Spacer()
            Image(systemName: "lock.heart.fill").font(.system(size: 52)).foregroundStyle(.blue)
            Text("Bóveda").font(.largeTitle.bold())
            if mode == .register {
                Text("Bóveda íntima cifrada de extremo a extremo. Si se separan, cualquiera puede borrarlas para los dos.")
                    .font(.callout).multilineTextAlignment(.center).foregroundStyle(.secondary).padding(.horizontal)
            }
            TextField("Tu email", text: $email)
                .textFieldStyle(.roundedBorder).textInputAutocapitalization(.never).keyboardType(.emailAddress)
            SecureField("Contraseña" + (mode == .register ? " (mín. 8)" : ""), text: $password)
                .textFieldStyle(.roundedBorder)
            if mode == .register {
                DatePicker("Fecha de nacimiento", selection: $birthDate, in: ...Date(), displayedComponents: .date)
                if !isAdult { Text("Debés ser mayor de 18 años.").font(.caption).foregroundStyle(.red) }
                Button("Crear cuenta") { Task { await session.register(email: email, password: password, birthDate: birthString) } }
                    .buttonStyle(.borderedProminent)
                    .disabled(email.isEmpty || password.count < 8 || !isAdult)
                Button("¿Ya tenés cuenta? Iniciar sesión") { mode = .login; session.errorMessage = nil }
                    .font(.footnote)
            } else {
                Button("Entrar") { Task { await session.login(email: email, password: password) } }
                    .buttonStyle(.borderedProminent)
                    .disabled(email.isEmpty || password.isEmpty)
                Button("Olvidé mi contraseña") {
                    if !email.isEmpty { Task { await session.requestPasswordReset(email: email) } }
                    else { session.errorMessage = "Ingresá tu email para recuperarla." }
                }.font(.footnote).padding(.top, 4)
                Button("¿No tenés cuenta? Crear una") { mode = .register; session.errorMessage = nil }
                    .font(.footnote)
            }
            if let err = session.errorMessage { Text(err).font(.caption).foregroundStyle(.red) }

            // SSO: Apple y Google (permisos mínimos: solo el email).
            HStack { Rectangle().frame(height: 1).opacity(0.2); Text("o").font(.caption).foregroundStyle(.secondary); Rectangle().frame(height: 1).opacity(0.2) }
                .padding(.vertical, 4)
            SSOButtons()
            Spacer()
        }.padding()
    }
}

// MARK: - Verify Email
struct VerifyView: View {
    @EnvironmentObject var session: Session
    @State private var code = ""

    var body: some View {
        VStack(spacing: 18) {
            Text("Verificá tu email").font(.title2.bold())
            Text("Te enviamos un código a \(session.pendingVerifyEmail ?? ""). Ingresalo para activar tu cuenta.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary).font(.callout)

            TextField("Código", text: $code).textFieldStyle(.roundedBorder).keyboardType(.numberPad)
            Button("Verificar") {
                Task { await session.verifyEmail(code: code) }
            }.buttonStyle(.borderedProminent).disabled(code.count < 4)

            Button("Reenviar código") { Task { await session.resendVerification() } }
                .font(.footnote)

            Button("Volver") { session.pendingVerifyEmail = nil; session.errorMessage = nil }
                .font(.footnote)

            if let err = session.errorMessage { Text(err).font(.caption).foregroundStyle(.red) }
        }.padding()
    }
}

// MARK: - Password Reset
struct PasswordResetView: View {
    @EnvironmentObject var session: Session
    @State private var code = ""
    @State private var newPw = ""

    var body: some View {
        VStack(spacing: 18) {
            Text("Recuperar contraseña").font(.title2.bold())
            Text("Ingresá el código enviado a \(session.pendingPasswordResetEmail ?? "") y tu nueva contraseña.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary).font(.callout)

            TextField("Código", text: $code).textFieldStyle(.roundedBorder).keyboardType(.numberPad)
            SecureField("Nueva contraseña (mín. 8)", text: $newPw).textFieldStyle(.roundedBorder)
            Button("Cambiar contraseña") {
                Task { await session.confirmPasswordReset(code: code, newPw: newPw) }
            }.buttonStyle(.borderedProminent).disabled(code.count < 4 || newPw.count < 8)
            Button("Cancelar") { session.pendingPasswordResetEmail = nil; session.errorMessage = nil }
                .font(.footnote)
            if let err = session.errorMessage { Text(err).font(.caption).foregroundStyle(.red) }
        }.padding()
    }
}

// MARK: - Restaurar acceso en un dispositivo nuevo (frase de recuperación)
struct RestoreView: View {
    @EnvironmentObject var session: Session
    @State private var phrase = ""
    var body: some View {
        VStack(spacing: 18) {
            Spacer()
            Image(systemName: "key.horizontal.fill").font(.system(size: 48)).foregroundStyle(.blue)
            Text("Restaurar acceso").font(.title2.bold())
            Text("Este dispositivo no tiene tu clave. Ingresá tu código de recuperación para recuperar el acceso a tu bóveda.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            TextField("Código de recuperación", text: $phrase, axis: .vertical)
                .textFieldStyle(.roundedBorder).textInputAutocapitalization(.never)
            Button("Restaurar") { Task { await session.restore(phraseBase64: phrase.trimmingCharacters(in: .whitespacesAndNewlines)) } }
                .buttonStyle(.borderedProminent).disabled(phrase.isEmpty)
            Spacer()
        }.padding()
    }
}

// MARK: - Mostrar la frase de recuperación una sola vez
struct RecoveryPhraseView: View {
    @EnvironmentObject var session: Session
    let phrase: String
    @State private var saved = false
    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: "exclamationmark.shield.fill").font(.system(size: 48)).foregroundStyle(.orange)
            Text("Guardá tu código de recuperación").font(.title3.bold()).multilineTextAlignment(.center)
            Text("Es la ÚNICA forma de recuperar tu bóveda si perdés el teléfono. Guardalo en un lugar seguro. Nadie más puede dártelo.")
                .font(.callout).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Text(phrase).font(.system(.body, design: .monospaced)).padding()
                .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12)).textSelection(.enabled)
            Toggle("Lo guardé en un lugar seguro", isOn: $saved)
            Button("Continuar") { session.recoveryPhraseToShow = nil }
                .buttonStyle(.borderedProminent).disabled(!saved)
        }.padding()
    }
}

// MARK: - Lista de grupos
struct GroupsView: View {
    @EnvironmentObject var session: Session
    @State private var newName = ""
    @State private var code = ""
    @State private var confirmingDelete = false

    var body: some View {
        NavigationStack {
            List {
                Section("Tus grupos") {
                    if session.vaults.isEmpty {
                        Text("Todavía no tenés grupos. Creá uno o unite con un código.")
                            .foregroundStyle(.secondary).font(.callout)
                    }
                    ForEach(session.vaults) { v in
                        Button { Task { await session.enterGroup(v.id) } } label: {
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(v.name ?? "Grupo").bold()
                                    Text("\(v.memberCount)/\(v.maxMembers) integrantes").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer(); Image(systemName: "chevron.right").foregroundStyle(.secondary)
                            }
                        }.tint(.primary)
                    }
                }
                Section("Crear un grupo (pareja, familia, equipo…)") {
                    TextField("Nombre del grupo", text: $newName)
                    Button("Crear grupo") { Task { await session.createGroup(name: newName); newName = "" } }
                        .disabled(newName.isEmpty)
                }
                Section("Unirme a un grupo") {
                    TextField("Código", text: $code).textInputAutocapitalization(.characters)
                    Button("Unirme") { Task { await session.joinGroup(code: code); code = "" } }
                        .disabled(code.isEmpty)
                }

                Section {
                    Button(role: .destructive) { confirmingDelete = true } label: {
                        Text("Eliminar mi cuenta").frame(maxWidth: .infinity)
                    }
                } footer: {
                    Text("Esto borra tu cuenta de forma permanente. Si quedás como único integrante de un grupo, ese grupo y sus fotos se borran también. No se puede deshacer.")
                }

                if let err = session.errorMessage {
                    Section { Text(err).foregroundStyle(.red).font(.caption) }
                }
            }
            .navigationTitle("Grupos")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Salir") { session.logout() } } }
            .task { await session.refresh() }
            .alert("¿Eliminar tu cuenta?", isPresented: $confirmingDelete) {
                Button("Eliminar", role: .destructive) { Task { await session.deleteAccount() } }
                Button("Cancelar", role: .cancel) {}
            } message: {
                Text("Esto borra tu cuenta de forma permanente. Si quedás como único integrante de un grupo, ese grupo y sus fotos se borran también. No se puede deshacer.")
            }
        }
    }
}

// MARK: - Grupo de 1: mostrar código para sumar gente
struct InviteView: View {
    @EnvironmentObject var session: Session
    let timer = Timer.publish(every: 3, on: .main, in: .common).autoconnect()
    var body: some View {
        VStack(spacing: 18) {
            HStack { Button("‹ Grupos") { session.leaveToGroups() }; Spacer() }
            Spacer()
            Text(session.vault?.name ?? "Grupo").font(.title2.bold())
            if let code = session.inviteCode {
                Text("Compartí este código para que se sumen (hasta \(session.vault?.maxMembers ?? 5)):").foregroundStyle(.secondary).multilineTextAlignment(.center)
                Text(code).font(.system(size: 40, weight: .bold, design: .monospaced)).textSelection(.enabled)
                Text("Esperando a que se unan…").font(.caption).foregroundStyle(.secondary)
            } else {
                Button("Mostrar código de invitación") { Task { await session.showInviteCode() } }
                    .buttonStyle(.borderedProminent)
            }
            Spacer()
        }.padding()
        .onReceive(timer) { _ in Task { await session.refresh() } }   // detecta cuando se suman
    }
}

// MARK: - Boveda (grilla)
struct VaultView: View {
    @EnvironmentObject var session: Session
    @State private var showSettings = false
    @State private var picked: Item?
    @State private var showCamera = false               // captura con cámara dentro de la app
    @State private var pickedPhoto: PhotosPickerItem?   // selección desde la galería
    @State private var uploading = false

    let cols = [GridItem(.flexible()), GridItem(.flexible())]
    let timer = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVGrid(columns: cols, spacing: 12) {
                    ForEach(session.items) { item in
                        TileView(item: item)
                            .onTapGesture {
                                if item.status == "shared" { picked = item }
                                else { Task { await session.confirm(item.id) } } // confirmar como intima
                            }
                    }
                    // Cámara dentro de la app: la foto se toma acá y va directo a la bóveda cifrada.
                    Button { showCamera = true } label: {
                        VStack(spacing: 6) {
                            if uploading { ProgressView() }
                            else { Image(systemName: "camera.fill"); Text("Tomar foto").font(.caption) }
                        }
                        .frame(maxWidth: .infinity, minHeight: 120)
                        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                    }
                    // Galería: PhotosPicker no pide permiso de fotos (corre fuera del proceso de la app).
                    PhotosPicker(selection: $pickedPhoto, matching: .images, photoLibrary: .shared()) {
                        VStack(spacing: 6) {
                            Image(systemName: "photo.on.rectangle"); Text("Elegir de galería").font(.caption)
                        }
                        .frame(maxWidth: .infinity, minHeight: 120)
                        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
                    }
                    .disabled(uploading)
                }.padding()
            }
            .navigationTitle(session.vault?.name ?? "Grupo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { session.leaveToGroups() } label: { Label("Grupos", systemImage: "chevron.left") }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button { Task { await session.showInviteCode() } } label: { Label("Invitar gente", systemImage: "person.badge.plus") }
                        Button { showSettings = true } label: { Label("Ajustes", systemImage: "gearshape") }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .safeAreaInset(edge: .top) {
                VStack(spacing: 0) {
                    if !session.alerts.isEmpty {
                        Label("Alguien del grupo intentó hacer una captura de pantalla", systemImage: "exclamationmark.triangle.fill")
                            .font(.caption).foregroundStyle(.white).padding(8).frame(maxWidth: .infinity).background(.orange)
                    }
                    // Quien se unió y espera la clave: se aprueba a mano, nunca se le da sola.
                    ForEach(session.pendingMembers, id: \.self) { uid in
                        HStack {
                            Text(tr("\(session.displayName(uid)) espera la clave del grupo. Dale acceso solo si sabes quién es.",
                                    "\(session.displayName(uid)) is waiting for the group key. Only give access if you know who it is."))
                                .font(.caption).frame(maxWidth: .infinity, alignment: .leading)
                            Button(tr("Dar acceso", "Give access")) { Task { await session.grantKey(uid) } }
                                .buttonStyle(.borderedProminent).controlSize(.small)
                        }
                        .padding(8).frame(maxWidth: .infinity).background(.thinMaterial)
                    }
                    if let code = session.inviteCode {
                        HStack { Text("Código para sumar gente:").font(.caption).foregroundStyle(.secondary)
                            Text(code).font(.system(.caption, design: .monospaced).bold()).textSelection(.enabled) }
                            .padding(8).frame(maxWidth: .infinity).background(.thinMaterial)
                    }
                }
            }
            .sheet(isPresented: $showSettings) { SettingsView() }
            .fullScreenCover(item: $picked) { ViewerView(item: $0) }
            .fullScreenCover(isPresented: $showCamera) {
                CameraPicker { jpeg in
                    Task { uploading = true; defer { uploading = false }
                        await session.upload(ImageUtil.normalizeJPEG(jpeg)) }   // downscale + recomprime
                }.ignoresSafeArea()
            }
            .onChange(of: pickedPhoto) { _, item in
                guard let item else { return }
                Task {
                    uploading = true; defer { uploading = false; pickedPhoto = nil }
                    if let data = try? await item.loadTransferable(type: Data.self) {
                        await session.upload(ImageUtil.normalizeJPEG(data))      // cifra antes de subir
                    }
                }
            }
            .onReceive(timer) { _ in Task { await session.refresh() } }
        }
    }
}

struct TileView: View {
    let item: Item
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 14).fill(LinearGradient(colors: [.indigo, .purple], startPoint: .topLeading, endPoint: .bottomTrailing))
            VStack {
                Image(systemName: item.status == "shared" ? "lock.fill" : "clock.fill").font(.title)
                Text(item.status == "shared" ? "Íntima · compartida" :
                        (item.confirmedByMe ? "Esperando al otro…" : "Confirmá para compartir"))
                    .font(.caption2).multilineTextAlignment(.center)
            }.foregroundStyle(.white).padding(8)
        }.frame(minHeight: 120)
    }
}

// MARK: - Visor (sin exportacion; detecta capturas)
struct ViewerView: View {
    @EnvironmentObject var session: Session
    @Environment(\.dismiss) var dismiss
    let item: Item
    @State private var image: UIImage?
    @State private var screenshotTaken = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VStack {
                HStack { Text("Solo dentro de la app").font(.caption).foregroundStyle(.secondary)
                    Spacer(); Button { dismiss() } label: { Image(systemName: "xmark") } }.padding()
                Spacer()
                if let image { Image(uiImage: image).resizable().scaledToFit().padding() }
                else { ProgressView().tint(.white) }
                if screenshotTaken {
                    Label("Se detectó una captura de pantalla", systemImage: "exclamationmark.triangle.fill")
                        .font(.caption).foregroundStyle(.orange).padding(8)
                }
                Spacer()
                // Barra deliberadamente SIN descargar / compartir / guardar; sí permite borrar.
                Text("👁️ Solo ver — sin descargar, compartir ni guardar")
                    .font(.caption2).foregroundStyle(.secondary)
                Button(role: .destructive) {
                    Task { await session.deleteItem(item.id); dismiss() }
                } label: { Label("Borrar esta foto", systemImage: "trash") }
                    .padding(.vertical, 8)
            }
        }
        .task { image = (await session.content(item.id)).flatMap(UIImage.init) }
        // iOS no permite bloquear capturas: se detectan y se AVISA a todo el grupo.
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.userDidTakeScreenshotNotification)) { _ in
            screenshotTaken = true
            Task { await session.reportScreenshot() }
        }
    }
}

// MARK: - Ajustes + borrado unilateral
struct SettingsView: View {
    @EnvironmentObject var session: Session
    @Environment(\.dismiss) var dismiss
    @State private var grace = true
    @State private var confirming = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Seguridad") {
                    Toggle("Ventana de gracia (cancelar en 60s)", isOn: $grace)
                    Label("Cifrado de extremo a extremo", systemImage: "checkmark.seal.fill")
                    Label("Capturas: iOS solo las detecta", systemImage: "info.circle")
                }
                Section {
                    Button(role: .destructive) { confirming = true } label: {
                        Label("Revocar y borrar todo", systemImage: "trash.fill")
                    }
                } footer: { Text("Acción unilateral: no requiere permiso de la otra persona. Borra todo para ambos.") }
            }
            .navigationTitle("Ajustes")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Cerrar") { dismiss() } } }
            .alert("¿Borrar todo el contenido compartido?", isPresented: $confirming) {
                Button("Borrar", role: .destructive) {
                    Task { await session.destroy(graceSeconds: grace ? 60 : 0); dismiss() }
                }
                Button("Cancelar", role: .cancel) {}
            } message: { Text("Es irreversible. La otra persona perderá el acceso de inmediato.") }
        }
    }
}

// MARK: - Countdown de borrado (ventana de gracia)
struct PendingDestroyView: View {
    @EnvironmentObject var session: Session
    @State private var remaining: Int = 0
    // Timer que refresca cada segundo.
    private let timer = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VStack(spacing: 18) {
                Image(systemName: "trash.fill").font(.system(size: 44)).foregroundStyle(.red)
                Text(remaining > 0 ? "\(remaining)" : "Borrando…")
                    .font(.system(size: 56, weight: .bold)).foregroundStyle(.red)
                    .contentTransition(.numericText())
                // El borrado es unilateral: solo quien lo inició puede cancelarlo.
                if session.vault?.destroyedBy == session.myUserId {
                    Text("Se borrará todo el contenido para ambos.\nPodés cancelar dentro de la ventana de gracia.")
                        .multilineTextAlignment(.center).foregroundStyle(.secondary)
                    Button {
                        Task { await session.cancelDestroy() }
                    } label: { Text("Cancelar borrado").bold().frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).tint(.blue).padding(.horizontal, 40)
                } else {
                    Text("La otra persona pidió borrar todo el contenido compartido. Va a desaparecer para ambos. Este borrado es unilateral y no se puede cancelar.")
                        .multilineTextAlignment(.center).foregroundStyle(.secondary).padding(.horizontal, 24)
                }
            }.padding()
        }
        .onAppear { recompute() }
        .onReceive(timer) { _ in
            recompute()
            if remaining <= 0 { Task { await session.refresh() } } // ejecuta el borrado del lado servidor
        }
    }

    private func recompute() {
        guard let at = session.vault?.destroyAt else { remaining = 0; return }
        remaining = max(0, Int((at / 1000) - Date().timeIntervalSince1970))
    }
}

// MARK: - Boveda destruida
struct DestroyedView: View {
    @EnvironmentObject var session: Session
    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: "trash.fill").font(.system(size: 48)).foregroundStyle(.secondary)
            Text("El contenido compartido ya no está disponible").font(.headline).multilineTextAlignment(.center)
            Text("La bóveda fue borrada. Nadie puede ver ni recuperar las fotos.")
                .foregroundStyle(.secondary).multilineTextAlignment(.center)
            Button("Cerrar sesión") { session.logout() }.padding(.top)
        }.padding()
    }
}
