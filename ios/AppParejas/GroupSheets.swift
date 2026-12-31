// GroupSheets.swift — Hojas de un grupo: invitar, ajustes, salir y denunciar.

import SwiftUI

/// Armazón de una hoja: título y contenido que se desplaza.
private struct SheetPage<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(.title2.weight(.medium)).padding(.bottom, 12).accessibilityAddTraits(.isHeader)
                content
            }.frame(maxWidth: .infinity, alignment: .leading).padding(24)
        }
        .scrollDismissesKeyboard(.interactively).foregroundStyle(Theme.onSurface)
        .presentationDragIndicator(.visible).presentationBackground(Theme.background)
    }
}

// MARK: - Invitar
struct InviteSheet: View {
    @Environment(Session.self) private var session
    @State private var sharing: Shared?
    @State private var busy = false
    var body: some View {
        SheetPage(title: s("invite_sheet_title")) {
            if let e = session.inviteError { ErrorText(e) }
            if session.renewingInvite && session.inviteCode == nil { ProgressView().frame(maxWidth: .infinity).padding(.vertical, 24) }
            if let code = session.inviteCode {
                let link = InviteKey.link(code)
                Text(s(link == nil ? "invite_sheet_body_short" : "invite_sheet_body") + " " + inviteExpiry(session.inviteExpiresAt))
                    .font(.subheadline).foregroundStyle(Theme.secondary)
                if let link { QRCode(text: link).frame(maxWidth: .infinity).padding(.vertical, 16) }
                Text(InviteKey.display(code)).font((code.count > InviteKey.idLength ? Font.title3 : .title).monospaced()).lineSpacing(6)
                    .multilineTextAlignment(.center).minimumScaleFactor(0.6).padding(.bottom, 10).frame(maxWidth: .infinity)
                    .accessibilityIdentifier("invitacion")
                CopyButton(text: code)
                Button(s("invite_send_short")) { sharing = Shared(text: inviteMessage(code, expiresAt: session.inviteExpiresAt)) }.buttonStyle(.main).padding(.top, 8)
                // El código deja de valer al momento, por si se mandó a quien no era.
                TextAction(s("invite_revoke"), color: Theme.error) { busy = true; Task { await session.revokeInvite(); busy = false } }.disabled(busy).frame(maxWidth: .infinity).padding(.top, 12)
                Text(s("invite_revoke_hint")).font(.footnote).foregroundStyle(Theme.secondary).multilineTextAlignment(.center).frame(maxWidth: .infinity)
            }
        }
        .presentationDetents([.large]).share($sharing)
    }
}

// MARK: - Ajustes
/// Arriba lo de todos los días; abajo y separado, lo que borra.
struct SettingsSheet: View {
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var reporting: MemberName?
    @State private var blocking: MemberName?
    @State private var removing: MemberName?
    @State private var leaving = false
    @State private var clearing = false
    @State private var destroying = false

    var body: some View {
        @Bindable var session = session
        SheetPage(title: s("settings")) {
            if let e = session.error { ErrorText(e) }
            Labeled(s("settings_name_label")) {
                TextField("", text: $name).textContentType(.givenName).accessibilityLabel(s("settings_name_label")).field()
                    .onChange(of: name) { _, v in if v.count > Names.max { name = String(v.prefix(Names.max)) } }
            }
            if !Names.clean(name).isEmpty, Names.clean(name) != session.myName {
                AsyncButton(s("save_name"), kind: .accent) { await session.saveName(name) }.padding(.top, 8)
            }
            Toggle(s("settings_grace"), isOn: $session.graceEnabled).font(.body.weight(.medium)).padding(.top, 18)
            Text(s(session.graceEnabled ? "settings_grace_on" : "settings_grace_off")).font(.footnote).foregroundStyle(Theme.secondary).padding(.top, 4)

            section("settings_privacy_title")
            VStack(alignment: .leading, spacing: 0) {
                ForEach(["settings_e2ee", "settings_screenshots", "settings_unilateral"], id: \.self) { Bullet(s($0)) }
            }.foregroundStyle(Theme.secondary)

            // Cualquiera puede sacar o bloquear a otro (se ve en el grupo) y denunciarlo (no se ve).
            let others = session.members.filter { $0.userId != session.myUserId }
            if !others.isEmpty {
                section("settings_members_title")
                ForEach(others) { m in
                    Text(session.nameOf(m.userId)).lineLimit(1).padding(.top, 6)
                    HStack(spacing: 8) {
                        TextAction(s("report")) { reporting = m }
                        TextAction(s("block"), color: Theme.error) { blocking = m }
                        TextAction(s("member_remove"), color: Theme.error) { removing = m }
                    }.padding(.leading, -8)
                }
            }

            Hairline().padding(.top, 22)
            section("settings_delete_title")
            DangerRow(s("settings_leave")) { leaving = true }
            Hairline()
            DangerRow(s("settings_clear")) { clearing = true }
            Hairline()
            DangerRow(s("settings_destroy")) { destroying = true }
        }
        .presentationDetents([.large])
        .onAppear { name = session.myName ?? "" }
        .sheet(item: $reporting) { m in ReportSheet(itemId: nil, userId: m.userId, who: session.nameOf(m.userId)) { dismiss() } }
        .sheet(isPresented: $leaving) { LeaveSheet() }
        .confirm($blocking, title: { s("block_title", session.nameOf($0.userId)) }, text: { s("block_text", session.nameOf($0.userId)) }, button: s("block")) { await session.blockMember($0.userId) }
        .confirm($removing, title: { s("member_remove_title", session.nameOf($0.userId)) }, text: { s("member_remove_text", session.nameOf($0.userId)) }, button: s("member_remove")) { await session.removeMember($0.userId) }
        .alert(s("clear_title"), isPresented: $clearing) {
            Button(s("clear_confirm"), role: .destructive) { dismiss(); Task { await session.clearAll() } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("clear_text")) }
        .alert(s("destroy_title"), isPresented: $destroying) {
            Button(s("destroy_confirm"), role: .destructive) { dismiss(); Task { await session.destroy() } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("destroy_text")) }
    }
    private func section(_ key: String) -> some View {
        Text(s(key)).font(.subheadline.weight(.medium)).foregroundStyle(Theme.secondary).padding(.top, 22).padding(.bottom, 8).accessibilityAddTraits(.isHeader)
    }
}

private extension View {
    /// Pregunta antes de hacer algo a una persona.
    func confirm(_ who: Binding<MemberName?>, title: (MemberName) -> String, text: @escaping (MemberName) -> String, button: String,
                 action: @escaping (MemberName) async -> Void) -> some View {
        alert(who.wrappedValue.map(title) ?? "", isPresented: Binding { who.wrappedValue != nil } set: { if !$0 { who.wrappedValue = nil } }, presenting: who.wrappedValue) { m in
            Button(button, role: .destructive) { Task { await action(m) } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(text($0)) }
    }
}

/// Salir del grupo, eligiendo qué pasa con las fotos propias.
private struct LeaveSheet: View {
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    @State private var deleteMine = true
    var body: some View {
        SheetPage(title: s("leave_title")) {
            Text(s("leave_text")).font(.subheadline)
            if session.keyHolders == .onlyMe { Text(s("leave_only_key")).font(.subheadline).foregroundStyle(Theme.error).padding(.top, 10) }
            Toggle(s("leave_delete_mine"), isOn: $deleteMine).font(.body.weight(.medium)).padding(.top, 18)
            Text(s(deleteMine ? "leave_delete_on" : "leave_delete_off")).font(.footnote).foregroundStyle(Theme.secondary).padding(.top, 4)
            if let e = session.error { ErrorText(e) }
            AsyncButton(s("leave_confirm"), kind: .danger) { await session.leaveGroup(deletePhotos: deleteMine) }.padding(.top, 20)
            Button(s("cancel")) { dismiss() }.buttonStyle(.wide(.quiet)).padding(.top, 10)
        }.presentationDetents([.medium, .large])
    }
}

// MARK: - Denunciar
/// Denunciar una foto o a una persona, con la opción de bloquearla a la vez. Avisa de que la foto no viaja: el servidor no
/// puede abrirla, y mandarla por otro lado sería peor.
struct ReportSheet: View {
    let itemId: String?
    let userId: String
    let who: String
    let onSent: () -> Void
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    @State private var reason: ReportReason?
    @State private var details = ""
    @State private var block = false
    @State private var failed = false

    var body: some View {
        SheetPage(title: itemId != nil ? s("report_photo_title") : s("report_person_title", who)) {
            Text(s("report_text")).font(.subheadline).foregroundStyle(Theme.secondary).padding(.bottom, 8)
            ForEach(ReportReason.allCases) { r in
                Button { reason = r } label: {
                    HStack(spacing: 12) {
                        Image(systemName: reason == r ? "largecircle.fill.circle" : "circle").foregroundStyle(reason == r ? Theme.primary : Theme.secondary).accessibilityHidden(true)
                        Text(r.text).multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                    }.frame(minHeight: 44).contentShape(.rect)
                }.buttonStyle(.plain).accessibilityAddTraits(reason == r ? .isSelected : [])
            }
            if reason == .minor { Text(s("report_minor_note")).font(.subheadline).foregroundStyle(Theme.error).padding(.vertical, 6) }
            Labeled(s("report_details")) {
                TextField("", text: $details, axis: .vertical).lineLimit(2...4).accessibilityLabel(s("report_details")).padding(.vertical, 12).field()
                    .onChange(of: details) { _, v in if v.count > ReportReason.maxDetails { details = String(v.prefix(ReportReason.maxDetails)) } }
            }
            // Si ya no está en el grupo (queda una foto suya) solo se puede denunciar.
            if session.members.contains(where: { $0.userId == userId }) {
                Toggle(s("report_also_block", who), isOn: $block).padding(.top, 14)
                if block { Text(s("block_text", who)).font(.footnote).foregroundStyle(Theme.secondary).padding(.top, 6) }
            }
            if failed { ErrorText(s("report_failed")) }
            AsyncButton(s("report_send")) {
                guard let reason else { return }
                failed = false
                guard await session.report(itemId: itemId, userId: userId, reason: reason, details: details) else { failed = true; return }
                if block { await session.blockMember(userId) }     // primero la denuncia: después ya no está en el grupo
                dismiss(); onSent()
            }.disabled(reason == nil).padding(.top, 18)
            Button(s("cancel")) { dismiss() }.buttonStyle(.wide(.quiet)).padding(.top, 10)
        }.presentationDetents([.large])
    }
}
