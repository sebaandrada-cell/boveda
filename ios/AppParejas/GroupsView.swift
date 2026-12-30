// GroupsView.swift — Lista de grupos. Entrar con un código y crear un grupo quedan fijos abajo, al alcance del pulgar; lo de
// la cuenta está en el menú de arriba, lejos del botón principal.

import SwiftUI

struct GroupsView: View {
    @Environment(Session.self) private var session
    @State private var newName = ""
    @State private var creating = false
    @State private var confirmingDelete = false
    @State private var confirmingCode = false

    var body: some View {
        @Bindable var session = session
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Logo(size: 34)
                Text(s("app_name")).font(.headline.weight(.heavy))
                Spacer()
                AccountMenu(confirmingCode: $confirmingCode, confirmingDelete: $confirmingDelete)
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if session.recoveryCode != nil {
                        StatusStrip(text: s("recovery_pending"), container: Theme.primaryContainer, content: Theme.onPrimaryContainer,
                                    action: s("recovery_pending_show")) { session.showRecoveryCode() }
                            .padding(.horizontal, -16).padding(.bottom, 8)
                    }
                    Text(s("groups_title")).font(.largeTitle.weight(.heavy)).accessibilityAddTraits(.isHeader)
                    Text(s("groups_subtitle")).font(.subheadline).foregroundStyle(Theme.secondary).padding(.top, 6).padding(.bottom, 16)
                    if session.vaults.isEmpty { Text(s("groups_empty")).font(.subheadline).foregroundStyle(Theme.secondary) }
                    ForEach(session.vaults) { v in
                        Button { Task { await session.openGroup(v.id) } } label: { GroupCard(vault: v) }.buttonStyle(.plain).padding(.vertical, 6)
                    }
                }.frame(maxWidth: .infinity, alignment: .leading).padding(.top, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            if let e = session.error { ErrorText(e) }
            joinRow
            if creating {
                TextField(s("group_name_label"), text: $newName).submitLabel(.done).field().padding(.top, 12)
                AsyncButton(s("create_group")) { await session.createGroup(newName.trimmingCharacters(in: .whitespaces)) }
                    .disabled(newName.allSatisfy(\.isWhitespace)).padding(.top, 8)
            } else {
                Button(s("new_group")) { creating = true }.buttonStyle(.main).padding(.top, 12)
            }
        }
        .padding(.horizontal, 20).padding(.bottom, 12).screen()
        .task { while !Task.isCancelled { await session.refresh(); try? await Task.sleep(for: .seconds(5)) } }
        .sheet(isPresented: Binding { session.blocked != nil } set: { if !$0 { session.blocked = nil } }) { BlockedSheet() }
        .alert(s("recovery_new"), isPresented: $confirmingCode) {
            Button(s("continue_btn")) { Task { await session.renewRecoveryCode() } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("recovery_new_text")) }
        .alert(s("delete_title"), isPresented: $confirmingDelete) {
            Button(s("delete"), role: .destructive) { Task { await session.deleteAccount() } }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("delete_text")) }
    }

    /// Sirve el código, el enlace o el mensaje entero que mandó quien invita.
    private var joinRow: some View {
        @Bindable var session = session
        return HStack(spacing: 10) {
            TextField(s("invite_code"), text: $session.joinCode).textInputAutocapitalization(.characters).autocorrectionDisabled().field()
                .onChange(of: session.joinCode) { _, v in
                    if let code = InviteKey.find(v), code != v { session.joinCode = code }
                }
            Button { Task { await session.join() } } label: {
                Text(s("join")).opacity(session.joining ? 0 : 1).overlay { if session.joining { ProgressView() } }.fixedSize()
            }
            .buttonStyle(.wide(.tonal)).fixedSize().disabled(session.joining || session.joinCode.allSatisfy(\.isWhitespace))
        }.padding(.top, 8)
    }
}

/// Aparte, para que el refresco de la lista no lo rehaga mientras está abierto.
private struct AccountMenu: View {
    @Binding var confirmingCode: Bool
    @Binding var confirmingDelete: Bool
    @Environment(Session.self) private var session
    @Environment(\.openURL) private var openURL
    var body: some View {
        Menu {
            Button(s("recovery_new")) { confirmingCode = true }
            Button(s("blocked_title")) { Task { await session.showBlocked() } }
            Button(s("terms_title")) { openURL(Pages.terms) }
            Button(s("settings_privacy_link")) { openURL(Pages.privacy) }
            Button(s("logout")) { Task { await session.logout() } }
            Divider()
            Button(s("delete_account"), role: .destructive) { confirmingDelete = true }
        } label: { MenuDots() }
        .accessibilityLabel(s("menu_more"))
    }
}

struct MenuDots: View {
    var body: some View { Image(systemName: "ellipsis").font(.title3).foregroundStyle(Theme.onSurface).frame(width: 44, height: 44).contentShape(.rect) }
}

private struct GroupCard: View {
    let vault: VaultSummary
    private var name: String { vault.name ?? s("group_default_name") }
    var body: some View {
        HStack(spacing: 14) {
            Text(name.trimmingCharacters(in: .whitespaces).prefix(1).uppercased()).font(.title3.weight(.heavy))
                .frame(width: 48, height: 48).background(Theme.surfaceVariant, in: .rect(cornerRadius: 14)).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.headline)
                Text(s("group_members", vault.memberCount, vault.maxMembers)).font(.footnote).foregroundStyle(Theme.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").foregroundStyle(Theme.secondary).accessibilityHidden(true)
        }
        .padding(16).background(Theme.surface, in: .rect(cornerRadius: 24)).contentShape(.rect(cornerRadius: 24))
    }
}

private struct BlockedSheet: View {
    @Environment(Session.self) private var session
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(s("blocked_title")).font(.title2.weight(.heavy)).accessibilityAddTraits(.isHeader)
                let people = session.blocked ?? []
                Text(s(people.isEmpty ? "blocked_empty" : "blocked_text")).font(.subheadline).foregroundStyle(Theme.secondary)
                ForEach(people) { p in
                    HStack {
                        Text(p.name ?? s("member_someone"))
                        Spacer()
                        TextAction(s("unblock")) { Task { await session.unblock(p.userId) } }
                    }
                }
                Button(s("close")) { session.blocked = nil }.buttonStyle(.wide(.tonal)).padding(.top, 8)
            }.frame(maxWidth: .infinity, alignment: .leading).padding(24)
        }
        .foregroundStyle(Theme.onSurface).presentationDetents([.medium, .large]).presentationBackground(Theme.surface)
    }
}
