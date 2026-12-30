// Design.swift — Colores y piezas que se repiten en las pantallas. Los colores son los de Android (Theme.kt).

import SwiftUI
import CoreImage.CIFilterBuiltins

extension Color {
    init(hex: UInt32) { self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255) }
}

enum Theme {
    static let primary = Color(hex: 0x5FD3B0), onPrimary = Color(hex: 0x07261D)
    static let primaryContainer = Color(hex: 0x1F4A3E), onPrimaryContainer = Color(hex: 0xCFF5E8)
    static let background = Color(hex: 0x0D1012), surface = Color(hex: 0x161B1F), surfaceVariant = Color(hex: 0x1E252A)
    static let onSurface = Color(hex: 0xF2F4F3), secondary = Color(hex: 0x98A4AA)
    static let warm = Color(hex: 0xF2C265), warmContainer = Color(hex: 0x2D2612)
    static let error = Color(hex: 0xFF9C8F), errorContainer = Color(hex: 0x2B1816)
    static let fieldBorder = Color(hex: 0x5C6B76)     // 3,47:1 sobre el fondo; WCAG pide 3:1
}

// MARK: - Botones
/// Botón ancho. `main`: el principal de la pantalla. `tonal`: el segundo. `danger`: borra, nunca va relleno.
struct WideButton: ButtonStyle {
    enum Kind { case main, tonal, outline, danger }
    var kind = Kind.main
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.bold)).multilineTextAlignment(.center)
            .foregroundStyle(text)
            .padding(.horizontal, 16).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 54)
            .background(fill, in: .rect(cornerRadius: 20))
            .overlay { if kind == .outline || kind == .danger { RoundedRectangle(cornerRadius: 20).strokeBorder(kind == .danger ? Theme.error : Theme.fieldBorder, lineWidth: 1.5) } }
            .contentShape(.rect(cornerRadius: 20))
            .opacity(enabled ? (configuration.isPressed ? 0.75 : 1) : 0.4)
    }
    private var fill: Color {
        switch kind { case .main: Theme.primary; case .tonal: Theme.primaryContainer; default: .clear }
    }
    private var text: Color {
        switch kind { case .main: Theme.onPrimary; case .tonal: Theme.onPrimaryContainer; case .outline: Theme.onSurface; case .danger: Theme.error }
    }
}
extension ButtonStyle where Self == WideButton {
    static var main: WideButton { WideButton() }
    static func wide(_ kind: WideButton.Kind) -> WideButton { WideButton(kind: kind) }
}

/// Botón de solo texto, con sitio de sobra para el dedo.
struct TextAction: View {
    let title: String
    var color = Theme.primary
    let action: () -> Void
    init(_ title: String, color: Color = Theme.primary, action: @escaping () -> Void) { self.title = title; self.color = color; self.action = action }
    var body: some View {
        Button(action: action) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(color).multilineTextAlignment(.center)
                .padding(.horizontal, 8).frame(minHeight: 44).contentShape(.rect)
        }.buttonStyle(.plain)
    }
}

/// Botón principal de una pantalla que llama al servidor: se apaga mientras espera, para no enviarlo dos veces.
struct AsyncButton: View {
    let title: String
    var kind = WideButton.Kind.main
    let action: () async -> Void
    @State private var busy = false
    init(_ title: String, kind: WideButton.Kind = .main, action: @escaping () async -> Void) { self.title = title; self.kind = kind; self.action = action }
    var body: some View {
        Button { busy = true; Task { await action(); busy = false } } label: {
            // El texto se queda en su sitio, invisible, para que el botón no cambie de tamaño ni de nombre.
            Text(title).opacity(busy ? 0 : 1).overlay { if busy { ProgressView().tint(kind == .main ? Theme.onPrimary : Theme.onSurface) } }
        }
        .buttonStyle(.wide(kind)).disabled(busy)
    }
}

// MARK: - Textos y campos
struct ErrorText: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text).font(.subheadline).foregroundStyle(Theme.error).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
            .onAppear { AccessibilityNotification.Announcement(text).post() }
    }
}
struct InfoText: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text).font(.subheadline).foregroundStyle(Theme.primary).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
            .onAppear { AccessibilityNotification.Announcement(text).post() }
    }
}

extension View {
    /// Campo de texto con borde.
    func field() -> some View {
        padding(.horizontal, 16).frame(minHeight: 54).background(Theme.surface, in: .rect(cornerRadius: 16))
            .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(Theme.fieldBorder, lineWidth: 1) }
    }
    /// Pantalla con el fondo de la app.
    func screen() -> some View { background(Theme.background.ignoresSafeArea()).foregroundStyle(Theme.onSurface) }
}

/// Campo con su nombre encima, que se sigue viendo al escribir.
struct Labeled<Content: View>: View {
    let label: String
    @ViewBuilder let content: Content
    init(_ label: String, @ViewBuilder content: () -> Content) { self.label = label; self.content = content() }
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.footnote.weight(.semibold)).foregroundStyle(Theme.secondary).accessibilityHidden(true)
            content
        }.padding(.top, 12)
    }
}

struct PasswordField: View {
    let label: String
    @Binding var text: String
    var new = false
    @State private var visible = false
    var body: some View {
        Labeled(label) {
            HStack {
                Group {
                    if visible { TextField("", text: $text).textInputAutocapitalization(.never).autocorrectionDisabled() }
                    else { SecureField("", text: $text) }
                }
                .textContentType(new ? .newPassword : .password).accessibilityLabel(label)
                TextAction(s(visible ? "hide" : "show")) { visible.toggle() }
            }.field()
            if new { Text(s("password_min")).font(.caption).foregroundStyle(Theme.secondary) }
        }
    }
}

/// Código de 6 cifras que llega por correo.
struct CodeField: View {
    @Binding var code: String
    var body: some View {
        Labeled(s("field_code")) {
            TextField("", text: $code).keyboardType(.numberPad).textContentType(.oneTimeCode).font(.title3.monospacedDigit())
                .accessibilityLabel(s("field_code")).field()
                .onChange(of: code) { _, v in
                    let clean = String(v.filter { ("0"..."9").contains($0) }.prefix(6))
                    if clean != v { code = clean }
                }
        }
    }
}

struct Logo: View {
    let size: CGFloat
    var body: some View { Image("logo_boveda").resizable().scaledToFit().frame(width: size, height: size).accessibilityHidden(true) }
}

/// Pantalla de un solo paso: título arriba, contenido que se desplaza y botones fijos abajo, al alcance del pulgar.
struct FormScreen<Content: View, Actions: View>: View {
    let title: String
    var text: String?
    var logo = false
    var onBack: (() -> Void)?
    @ViewBuilder let content: Content
    @ViewBuilder let actions: Actions

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if let onBack {
                        Button(action: onBack) { Label(s("back"), systemImage: "chevron.left").font(.subheadline.weight(.semibold)).frame(minHeight: 44).contentShape(.rect) }
                            .buttonStyle(.plain).foregroundStyle(Theme.primary)
                    } else { Color.clear.frame(height: 24) }
                    if logo { Logo(size: 68).padding(.bottom, 8) }
                    Text(title).font(.title.weight(.heavy)).accessibilityAddTraits(.isHeader)
                    if let text { Text(text).font(.subheadline).foregroundStyle(Theme.secondary).padding(.top, 6).padding(.bottom, 10) }
                    content
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 24).padding(.bottom, 16)
            }
            .scrollDismissesKeyboard(.interactively)
            VStack(spacing: 4) { actions }.padding(.horizontal, 24).padding(.vertical, 12)
        }.screen()
    }
}

/// Franja de estado, con una acción si hace falta.
struct StatusStrip: View {
    let text: String
    var container = Theme.surfaceVariant
    var content = Theme.onSurface
    var action: String?
    var onAction: () -> Void = {}
    var body: some View {
        HStack(spacing: 4) {
            Text(text).font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 12)
            if let action { TextAction(action, color: content, action: onAction) }
        }
        .foregroundStyle(content).padding(.leading, 16).padding(.trailing, action == nil ? 16 : 6)
        .background(container, in: .rect(cornerRadius: 18)).padding(.horizontal, 16).padding(.vertical, 5)
    }
}

/// Copia un código que da acceso a algo: no pasa a otros aparatos y se borra del portapapeles a los dos minutos.
func copySecret(_ text: String) {
    UIPasteboard.general.setItems([["public.utf8-plain-text": text]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
}

/// Botón que copia y lo dice.
struct CopyButton: View {
    let text: String
    @State private var copied = false
    var body: some View {
        Button(s(copied ? "code_copied" : "copy_code")) { copySecret(text); copied = true }
            .buttonStyle(.wide(.tonal))
            .task(id: copied) { if copied { try? await Task.sleep(for: .seconds(3)); copied = false } }
    }
}

/// QR negro sobre blanco con su margen: así lo leen las cámaras aunque la app sea oscura.
struct QRCode: View {
    let text: String
    var body: some View {
        if let image = Self.image(text) {
            Image(decorative: image, scale: 1).interpolation(.none).resizable().scaledToFit().padding(20).background(.white)
                .frame(width: 216, height: 216).clipShape(.rect(cornerRadius: 12))
                .accessibilityElement().accessibilityLabel(s("invite_qr_desc")).accessibilityAddTraits(.isImage)
        }
    }
    static func image(_ text: String) -> CGImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8); f.correctionLevel = "L"
        guard let out = f.outputImage else { return nil }
        return CIContext().createCGImage(out, from: out.extent)
    }
}

/// Un texto que se comparte con la hoja del sistema.
struct Shared: Identifiable { let text: String; var id: String { text } }
extension View {
    func share(_ item: Binding<Shared?>) -> some View { sheet(item: item) { ShareSheet(text: $0.text).presentationDetents([.medium, .large]) } }
}
