// Design.swift — Colores y piezas que se repiten en las pantallas. Los colores son los de Android (Theme.kt), y el estilo
// también: sin cajas, líneas finas, un solo botón relleno por pantalla y el verde solo para la acción principal y lo nuevo.

import SwiftUI
import CoreImage.CIFilterBuiltins

extension Color {
    init(hex: UInt32) { self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255) }
}

enum Theme {
    static let primary = Color(hex: 0x5FD3B0), onPrimary = Color(hex: 0x07261D)
    static let primaryContainer = Color(hex: 0x1F4A3E), onPrimaryContainer = Color(hex: 0xCFF5E8)
    static let background = Color(hex: 0x0D1012), surfaceVariant = Color(hex: 0x1E252A)
    static let onSurface = Color(hex: 0xF2F4F3), secondary = Color(hex: 0x98A4AA)
    static let warm = Color(hex: 0xF2C265)
    static let error = Color(hex: 0xFF9C8F)
    static let hairline = Color(hex: 0x232A2F)
    static let corner: CGFloat = 10
    static let fieldBorder = Color(hex: 0x5C6B76)     // 3,47:1 sobre el fondo; WCAG pide 3:1
}

// MARK: - Botones
/// Botón de una pantalla. `main`: el único relleno. `quiet`: la segunda opción, solo texto. `accent`: igual, en verde. `danger`:
/// borra, nunca va relleno. `tonal`: relleno suave, donde no hay otro.
struct WideButton: ButtonStyle {
    enum Kind { case main, quiet, accent, danger, tonal }
    var kind = Kind.main
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(kind == .quiet || kind == .danger ? .regular : .medium)).multilineTextAlignment(.center)
            .foregroundStyle(text)
            .padding(.horizontal, 16).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: kind == .main || kind == .tonal ? 52 : 48)
            .background(fill, in: .rect(cornerRadius: Theme.corner)).contentShape(.rect)
            .opacity(enabled ? (configuration.isPressed ? 0.75 : 1) : 0.4)
    }
    private var fill: Color {
        switch kind { case .main: Theme.primary; case .tonal: Theme.primaryContainer; default: .clear }
    }
    private var text: Color {
        switch kind { case .main: Theme.onPrimary; case .quiet: Theme.onSurface; case .accent: Theme.primary; case .danger: Theme.error; case .tonal: Theme.onPrimaryContainer }
    }
}
extension ButtonStyle where Self == WideButton {
    static var main: WideButton { WideButton() }
    static func wide(_ kind: WideButton.Kind) -> WideButton { WideButton(kind: kind) }
}

/// Una acción que borra, en una lista: fila de texto en el color de error. Siempre pregunta antes.
struct DangerRow: View {
    let title: String
    let action: () -> Void
    init(_ title: String, action: @escaping () -> Void) { self.title = title; self.action = action }
    var body: some View {
        Button(action: action) {
            Text(title).foregroundStyle(Theme.error).multilineTextAlignment(.leading).padding(.vertical, 14)
                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).contentShape(.rect)
        }.buttonStyle(.plain)
    }
}

/// Línea fina entre filas: separa sin meter cada cosa en su caja.
struct Hairline: View {
    var color = Theme.hairline
    var body: some View { color.frame(height: 1).accessibilityHidden(true) }
}

/// Botón de solo texto, con sitio de sobra para el dedo.
struct TextAction: View {
    let title: String
    var color = Theme.primary
    let action: () -> Void
    init(_ title: String, color: Color = Theme.primary, action: @escaping () -> Void) { self.title = title; self.color = color; self.action = action }
    var body: some View {
        Button(action: action) {
            Text(title).font(.subheadline.weight(.medium)).foregroundStyle(color).multilineTextAlignment(.center)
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
        padding(.horizontal, 16).frame(minHeight: 54).contentShape(.rect)
            .overlay { RoundedRectangle(cornerRadius: Theme.corner).strokeBorder(Theme.fieldBorder, lineWidth: 1) }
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
            Text(label).font(.footnote).foregroundStyle(Theme.secondary).accessibilityHidden(true)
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

/// La bóveda del icono, en una línea. Es decorativa: el nombre de la app va escrito al lado.
struct VaultMark: View {
    let size: CGFloat
    var body: some View { Image("vault").resizable().scaledToFit().foregroundStyle(Theme.primary).frame(width: size, height: size).accessibilityHidden(true) }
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
                        Button(action: onBack) { Image(systemName: "chevron.left").font(.title3.weight(.medium)).frame(width: 44, height: 44, alignment: .leading).contentShape(.rect) }
                            .buttonStyle(.plain).accessibilityLabel(s("back"))
                    } else { Color.clear.frame(height: 24) }
                    if logo { VaultMark(size: 40).padding(.bottom, 14) }
                    Text(title).font(.title.weight(.medium)).accessibilityAddTraits(.isHeader)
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

/// Una línea de estado, con una acción si hace falta. `tone` es el color del punto y de la acción; sin él es una nota y va en
/// gris. Lo que borra o ha fallado lleva además el texto en ese color.
struct StatusStrip: View {
    let text: String
    var tone: Color?
    var action: String?
    var inset: CGFloat = 16
    var onAction: () -> Void = {}
    var body: some View {
        HStack(spacing: 10) {
            if let tone { Circle().fill(tone).frame(width: 6, height: 6).accessibilityHidden(true) }
            Text(text).font(.subheadline).foregroundStyle(tone == nil ? Theme.secondary : tone == Theme.error ? Theme.error : Theme.onSurface)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
            if let action { TextAction(action, color: tone ?? Theme.primary, action: onAction).padding(.trailing, -8) }
        }.padding(.horizontal, inset)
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
            .buttonStyle(.wide(.accent))
            .task(id: copied) { if copied { try? await Task.sleep(for: .seconds(3)); copied = false } }
    }
}

/// QR negro sobre blanco con su margen: así lo leen las cámaras aunque la app sea oscura.
struct QRCode: View {
    let text: String
    var body: some View {
        if let image = Self.image(text) {
            Image(decorative: image, scale: 1).interpolation(.none).resizable().scaledToFit().padding(20).background(.white)
                .frame(width: 216, height: 216).clipShape(.rect(cornerRadius: 6))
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
