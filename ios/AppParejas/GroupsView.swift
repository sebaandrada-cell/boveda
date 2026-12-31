// GroupsView.swift — Lista de grupos. Entrar con un código y crear un grupo quedan fijos abajo, al alcance del pulgar, y cada
// uno enseña su campo al tocarlo; lo de la cuenta está en el menú de arriba, lejos del botón principal.

import SwiftUI

struct GroupsView: View {
    @Environment(Session.self) private var session
    @State private var newName = ""
    @State private var creating = false
    @State private var joinOpen = false
    @State private var confirmingDelete = false
    @State private var confirmingCode = false
    @State private var showingNews = false
    @State private var newsBlocked = false       // el iPhone no deja avisar a esta app
    @FocusState private var typing: Bool
    private var joining: Bool { joinOpen || !session.joinCode.isEmpty }

    var body: some View {
        @Bindable var session = session
        VStack(spacing: 0) {
            HStack {
                Text(s("groups_title")).font(.title.weight(.medium)).accessibilityAddTraits(.isHeader)
                Spacer()
                AccountMenu(confirmingCode: $confirmingCode, confirmingDelete: $confirmingDelete) {
                    newsBlocked = session.newsOn ? await NewsAlerts.denied() : false
                    showingNews = true
                }.padding(.trailing, -12)
            }.padding(.top, 12).padding(.bottom, 4)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if session.recoveryCode != nil {
                        StatusStrip(text: s("recovery_pending"), tone: Theme.primary, action: s("recovery_pending_show"), inset: 0) { session.showRecoveryCode() }
                    }
                    if session.vaults.isEmpty { Text(s("groups_empty")).padding(.top, 10).padding(.bottom, 18) }
                    ForEach(session.vaults) { v in
                        Hairline()
                        Button { Task { await session.openGroup(v.id) } } label: { GroupRow(vault: v, news: News.fresh(v, session.newsSeen)) }.buttonStyle(.plain)
                    }
                    Hairline()
                    Text(s("groups_subtitle")).font(.footnote).foregroundStyle(Theme.secondary).padding(.vertical, 14)
                }.frame(maxWidth: .infinity, alignment: .leading).padding(.top, 10)
            }
            .scrollDismissesKeyboard(.interactively)
            if let e = session.error { ErrorText(e) }
            actions
        }
        .padding(.horizontal, 24).padding(.bottom, 12).screen()
        .task { await session.keepFresh(every: .seconds(5)) }
        .alert(s("news_title"), isPresented: $showingNews) { newsButtons } message: { Text(s(newsBlocked ? "news_blocked" : "news_text")) }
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

    @ViewBuilder private var actions: some View {
        @Bindable var session = session
        if creating {
            TextField(s("group_name_label"), text: $newName).submitLabel(.done).focused($typing).field().padding(.top, 8)
            AsyncButton(s("create_group")) { await session.createGroup(newName.trimmingCharacters(in: .whitespaces)) }
                .disabled(newName.allSatisfy(\.isWhitespace)).padding(.top, 10)
            cancel
        } else if joining {
            // Sirve el código, el enlace o el mensaje entero que mandó quien invita.
            TextField(s("invite_code"), text: $session.joinCode).textInputAutocapitalization(.characters).autocorrectionDisabled()
                .submitLabel(.done).focused($typing).field().padding(.top, 8)
                .onChange(of: session.joinCode) { _, v in
                    if let code = InviteKey.find(v), code != v { session.joinCode = code }
                }
            AsyncButton(s("join")) { await session.join() }.disabled(session.joinCode.allSatisfy(\.isWhitespace)).padding(.top, 10)
            cancel
        } else {
            Button(s("have_invite")) { joinOpen = true; typing = true }.buttonStyle(.wide(.quiet))
            Button(s("new_group")) { creating = true; typing = true }.buttonStyle(.main).padding(.top, 8)
        }
    }
    private var cancel: some View {
        Button(s("cancel")) { creating = false; joinOpen = false; newName = ""; session.joinCode = ""; session.error = nil }.buttonStyle(.wide(.quiet))
    }

    // MARK: Avisos
    @ViewBuilder private var newsButtons: some View {
        if newsBlocked {
            Button(s("news_settings")) { if let u = URL(string: UIApplication.openNotificationSettingsURLString) { UIApplication.shared.open(u) } }
        }
        if session.newsOn { Button(s("news_off")) { Task { await session.disableNews() } } }
        else if !newsBlocked {
            Button(s("news_on")) {
                Task {
                    if await NewsAlerts.askPermission() { await session.enableNews() } else { newsBlocked = true; showingNews = true }
                }
            }
        }
        Button(s("cancel"), role: .cancel) {}
    }
}

/// Aparte, para que el refresco de la lista no lo rehaga mientras está abierto.
private struct AccountMenu: View {
    @Binding var confirmingCode: Bool
    @Binding var confirmingDelete: Bool
    let showNews: () async -> Void
    @Environment(Session.self) private var session
    @Environment(\.openURL) private var openURL
    var body: some View {
        Menu {
            Button(s("news_title")) { Task { await showNews() } }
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
    var body: some View { Image(systemName: "ellipsis").font(.title3).foregroundStyle(Theme.secondary).frame(width: 44, height: 44).contentShape(.rect) }
}

private struct GroupRow: View {
    let vault: VaultSummary
    let news: Bool
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(vault.name ?? s("group_default_name"))
                Text(s("group_members", vault.memberCount, vault.maxMembers)).font(.subheadline).foregroundStyle(Theme.secondary)
            }
            Spacer(minLength: 0)
            if news { Text(s("group_news")).font(.subheadline).foregroundStyle(Theme.primary) }
        }
        .padding(.vertical, 12).frame(minHeight: 72).contentShape(.rect)
    }
}

private struct BlockedSheet: View {
    @Environment(Session.self) private var session
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(s("blocked_title")).font(.title2.weight(.medium)).accessibilityAddTraits(.isHeader)
                let people = session.blocked ?? []
                Text(s(people.isEmpty ? "blocked_empty" : "blocked_text")).font(.subheadline).foregroundStyle(Theme.secondary)
                ForEach(people) { p in
                    HStack {
                        Text(p.name ?? s("member_someone"))
                        Spacer()
                        TextAction(s("unblock")) { Task { await session.unblock(p.userId) } }
                    }
                }
                Button(s("close")) { session.blocked = nil }.buttonStyle(.wide(.quiet)).padding(.top, 8)
            }.frame(maxWidth: .infinity, alignment: .leading).padding(24)
        }
        .foregroundStyle(Theme.onSurface).presentationDetents([.medium, .large]).presentationBackground(Theme.background)
    }
}
