// VaultView.swift — Dentro de un grupo: las fotos (con la invitación arriba mientras no hay nadie más), la espera de la clave y
// la cuenta atrás cuando alguien borra el grupo.

import SwiftUI
import PhotosUI

extension Session {
    /// Nombre de un integrante, o «Miembro N».
    func nameOf(_ userId: String) -> String { Names.of(userId, in: members) { s("member_n", $0) } }
    /// Quién subió una foto: «Tú», su nombre o, si ya no está en el grupo, «Alguien».
    func uploader(_ userId: String) -> String {
        if userId == myUserId { return s("tile_you") }
        return members.contains { $0.userId == userId } ? nameOf(userId) : s("member_someone")
    }
}

struct VaultView: View {
    @Environment(Session.self) private var session
    @State private var viewing: Item?
    @State private var showingSettings = false
    @State private var showingCamera = false
    @State private var showingPicker = false
    @State private var picked: [PhotosPickerItem] = []
    @State private var sharing: Shared?
    // Las fotos salen tapadas. Destaparlas todas pide confirmación y dura lo que esta pantalla: al volver a los grupos o
    // bloquearse la app se tapan otra vez.
    @State private var uncovered = false
    @State private var confirmingUncover = false
    @State private var now = Date()

    private var solo: Bool { (session.vault?.memberCount ?? 0) < 2 && !session.waitingForKey }
    private var uploading: Bool { session.sending?.running == true }
    private var hasPhotos: Bool { !session.waitingForKey && session.items.contains { $0.kind == .photo } }

    var body: some View {
        VStack(spacing: 0) {
            header
            strips
            if session.waitingForKey { WaitingForKey() } else { grid }
            actions
        }
        .screen()
        .task { while !Task.isCancelled { await session.refresh(); try? await Task.sleep(for: .seconds(3)) } }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                if Date().timeIntervalSince(now) > 30 || session.items.contains(where: { $0.deleteAt != nil }) { now = Date() }
            }
        }
        .task(id: session.notice) {
            guard let notice = session.notice else { return }
            AccessibilityNotification.Announcement(notice).post()
            try? await Task.sleep(for: .seconds(5))
            if !Task.isCancelled { session.notice = nil }
        }
        .onChange(of: uploading, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .onChange(of: picked) { _, items in if !items.isEmpty { session.send(items.map(Photo.picked)); picked = [] } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.userDidTakeScreenshotNotification)) { _ in
            if viewing == nil, uncovered, hasPhotos { session.reportScreenshot() }     // el visor avisa de lo suyo
        }
        .photosPicker(isPresented: $showingPicker, selection: $picked, maxSelectionCount: Sending<Photo>.pickMax, selectionBehavior: .ordered, matching: .images)
        .fullScreenCover(isPresented: $showingCamera) { CameraPicker { session.send([.camera(UUID(), $0)]) }.ignoresSafeArea() }
        .fullScreenCover(item: $viewing) { ViewerView(start: $0.id, allUncovered: uncovered) }
        .sheet(isPresented: $showingSettings) { SettingsSheet() }
        .sheet(isPresented: Binding { session.inviteCode != nil || session.inviteError != nil } set: {
            if !$0 { session.inviteCode = nil; session.inviteError = nil }
        }) { InviteSheet() }
        .share($sharing)
        .alert(s("photos_show_title"), isPresented: $confirmingUncover) {
            Button(s("photos_show_all")) { uncovered = true }
            Button(s("cancel"), role: .cancel) {}
        } message: { Text(s("photos_show_text")) }
    }

    private var header: some View {
        HStack(spacing: 0) {
            Button { session.closeGroup() } label: { Image(systemName: "chevron.left").font(.title3.weight(.semibold)).frame(width: 44, height: 44).contentShape(.rect) }
                .buttonStyle(.plain).accessibilityLabel(s("groups_back"))
            VStack(alignment: .leading, spacing: 0) {
                Text(session.vault?.name ?? s("group_default_name")).font(.title3.weight(.heavy)).lineLimit(1).accessibilityAddTraits(.isHeader)
                let who = solo ? s("solo_subtitle") : Names.header(session.members, me: session.myUserId, you: s("member_you")) { s("member_n", $0) }
                if !who.isEmpty { Text(who).font(.caption).foregroundStyle(Theme.secondary).lineLimit(1) }
            }
            Spacer(minLength: 4)
            // Destapa o tapa todas. Solo cuenta lo que ya se puede ver: las nuevas se abren una a una.
            if hasPhotos {
                Button { if uncovered { uncovered = false } else { confirmingUncover = true } } label: {
                    Image(systemName: uncovered ? "eye.slash" : "eye").font(.title3).frame(width: 44, height: 44).contentShape(.rect)
                }.buttonStyle(.plain).accessibilityLabel(s(uncovered ? "photos_cover" : "photos_uncover"))
            }
            VaultMenu(solo: solo, showingSettings: $showingSettings)
        }
        .padding(.horizontal, 8).padding(.vertical, 6)
    }

    // MARK: Franjas de estado
    @ViewBuilder private var strips: some View {
        let deleting = session.items.filter { $0.deleteAt != nil && $0.deletedBy == session.myUserId }
        let needsName = !session.members.isEmpty && (session.myName ?? "").allSatisfy(\.isWhitespace)
        switch pickStatus(screenshot: !session.alerts.isEmpty, deleting: deleting.count, notice: session.notice, needsName: needsName) {
        case .deleting:
            StatusStrip(text: plural("status_deleting", deleting.count, secondsLeft(until: deleting.compactMap(\.deleteAt).min() ?? 0, now: now)),
                        container: Theme.errorContainer, content: Theme.error, action: s("undo")) { Task { await session.undoDeletes() } }
        case .screenshot: StatusStrip(text: s("status_screenshot"), container: Theme.warmContainer, content: Theme.warm)
        case .notice: StatusStrip(text: session.notice ?? "", container: Theme.primaryContainer, content: Theme.onPrimaryContainer)
        case .nameHint: StatusStrip(text: s("status_name_hint"), action: s("add")) { showingSettings = true }
        case .none: EmptyView()
        }
        if let e = session.error { ErrorText(e).padding(.horizontal, 16) }
        if let up = session.sending {
            if up.running, up.total > 1 || up.group != session.currentVaultId {
                StatusStrip(text: s("upload_progress", up.position, up.total), action: up.left.count > 1 ? s("cancel") : nil) { session.cancelUploads() }
            } else if let why = up.stopped, up.group == session.currentVaultId {
                StatusStrip(text: plural("upload_left", up.left.count) + " " + why.text, container: Theme.errorContainer, content: Theme.error,
                            action: s("upload_retry")) { session.retryUploads() }
            }
        }
        // Quién entró, salió o fue sacado en las últimas 24 horas. Lo ve todo el grupo.
        if let e = GroupEvents.latest(session.events, now: now, me: session.myUserId) { StatusStrip(text: text(e)) }
        // Quien entró y espera la clave: se aprueba a mano, nunca se le da sola.
        ForEach(session.pendingMembers, id: \.self) { id in
            StatusStrip(text: s("key_request", session.nameOf(id)), container: Theme.primaryContainer, content: Theme.onPrimaryContainer,
                        action: s("key_grant")) { Task { await session.grantKey(id) } }
        }
    }
    private func text(_ e: GroupEvent) -> String {
        let name = (e.name ?? "").allSatisfy(\.isWhitespace) ? nil : e.name
        switch e.kind {
        case "removed":
            let gone = name ?? s("member_someone")
            return e.by == session.myUserId ? s("event_removed_you", gone) : s("event_removed", session.nameOf(e.by), gone)
        case "joined": return s("event_joined", name ?? session.nameOf(e.userId))
        default: return s("event_left", name ?? s("member_someone"))
        }
    }

    // MARK: Fotos
    private var grid: some View {
        let days = Timeline.days(session.items)
        let newest = days.first?.items.first
        return ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    Color.clear.frame(height: 0).id("arriba")
                    if solo { SoloCard(sharing: $sharing) }
                    if session.items.isEmpty {
                        Text(s(solo ? "solo_empty" : "vault_empty")).font(.subheadline).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
                            .padding(.horizontal, 16).padding(.vertical, solo ? 24 : 80)
                    }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                        ForEach(days) { day in
                            Section {
                                ForEach(day.items) { item in
                                    Button { viewing = item } label: { Tile(item: item, covered: !uncovered, now: now) }.buttonStyle(.plain)
                                }
                            } header: {
                                if let date = day.date {
                                    Text(dayLabel(date, today: now)).font(.footnote.weight(.bold)).foregroundStyle(Theme.secondary)
                                        .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 8).accessibilityAddTraits(.isHeader)
                                }
                            }
                        }
                    }
                }.padding(16)
            }
            // Una foto propia recién subida se ve; con una de otra persona no se mueve lo que se está mirando.
            .onChange(of: newest?.id) { old, _ in if old != nil, newest?.uploader == session.myUserId { withAnimation { proxy.scrollTo("arriba", anchor: .top) } } }
        }
    }

    private var actions: some View {
        HStack(spacing: 10) {
            Button { session.error = nil; showingCamera = true } label: {
                Text(s("take_photo")).opacity(uploading ? 0 : 1).overlay { if uploading { ProgressView().tint(Theme.onPrimary) } }
            }.buttonStyle(.main)
            Button { session.error = nil; showingPicker = true } label: { Text(s("gallery")).fixedSize() }.buttonStyle(.wide(.tonal)).fixedSize()
        }
        .disabled(uploading || session.waitingForKey).padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 12)
    }
}

/// Aparte, para que el refresco de cada 3 segundos no rehaga el menú mientras está abierto: se perdería el toque.
private struct VaultMenu: View {
    let solo: Bool
    @Binding var showingSettings: Bool
    @Environment(Session.self) private var session
    var body: some View {
        Menu {
            if !solo { Button(s("invite")) { Task { await session.showInviteCode() } } }
            Button(s("settings")) { showingSettings = true }
        } label: { MenuDots() }.accessibilityLabel(s("menu_more"))
    }
}

// MARK: - Un cuadro de la cuadrícula
/// Tapado dice de quién es la foto y a qué hora llegó; de las que aún no se han abierto, que son nuevas.
private struct Tile: View {
    let item: Item
    let covered: Bool
    let now: Date
    @Environment(Session.self) private var session

    var body: some View {
        let kind = item.kind, who = session.uploader(item.uploader), time = item.date.map(timeLabel)
        let shown = kind == .photo && !covered
        Color.clear.aspectRatio(1, contentMode: .fit)
            .overlay(alignment: .bottomLeading) {
                if shown { Thumbnail(item: item) } else {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(who).font(.subheadline.weight(.bold)).lineLimit(1)
                        Text(detail(kind, time)).font(.caption).foregroundStyle(colors(kind).text).lineLimit(2)
                    }.padding(10)
                }
            }
            .background(colors(kind).fill)
            .clipShape(.rect(cornerRadius: 18)).contentShape(.rect(cornerRadius: 18))
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(spoken(kind, shown: shown, who: who, time: time))
            .accessibilityAddTraits(.isButton)
    }
    private func colors(_ kind: TileKind) -> (fill: Color, text: Color) {
        switch kind {
        case .tap: (Theme.primaryContainer, Theme.onPrimaryContainer)
        case .deleting: (Theme.errorContainer, Theme.error)
        default: (Theme.surfaceVariant, Theme.secondary)
        }
    }
    /// Lo que dice el lector de pantalla.
    private func spoken(_ kind: TileKind, shown: Bool, who: String, time: String?) -> String {
        let what = s(kind == .tap ? "tile_desc_new" : shown ? "viewer_photo_desc" : "tile_covered")
        let extra = kind == .tap || kind == .photo ? time : detail(kind, time)
        return what + ". " + [who, extra].compactMap { $0 }.joined(separator: ", ")
    }
    private func detail(_ kind: TileKind, _ time: String?) -> String {
        switch kind {
        case .photo: time ?? s("tile_covered")
        case .deleting: s("tile_deleting", secondsLeft(until: item.deleteAt ?? 0, now: now))
        case .waiting: s("tile_waiting", item.confirmations, session.vault?.memberCount ?? 0)
        case .tap: s("tile_new") + (time.map { ", " + $0 } ?? "")
        }
    }
}

private struct Thumbnail: View {
    let item: Item
    @Environment(Session.self) private var session
    @State private var image: UIImage?
    var body: some View {
        GeometryReader { g in
            if let image = image ?? session.cachedThumb(item.id) {
                Image(uiImage: image).resizable().scaledToFill().frame(width: g.size.width, height: g.size.height).clipped()
            } else { ProgressView().frame(width: g.size.width, height: g.size.height) }
        }
        .task(id: item.id) {
            var wait = 2.0
            try? await Task.sleep(for: .milliseconds(100))      // al pasar deprisa no se pide lo que no llega a verse
            while !Task.isCancelled, image == nil, wait < 64 {
                image = await session.thumb(item)
                if image == nil { try? await Task.sleep(for: .seconds(wait)); wait *= 2 }   // sin conexión, o demasiadas seguidas
            }
        }
    }
}

// MARK: - Nadie más en el grupo, y esperando la clave
/// Cómo invitar. Las fotos se pueden ir guardando igual.
private struct SoloCard: View {
    @Binding var sharing: Shared?
    @Environment(Session.self) private var session
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(s("solo_title")).font(.title3.weight(.heavy)).accessibilityAddTraits(.isHeader)
            Text(s("solo_body")).font(.subheadline).foregroundStyle(Theme.secondary).padding(.top, 6).padding(.bottom, 16)
            AsyncButton(s("invite_send")) {
                if let code = await session.fetchInviteCode() { sharing = Shared(text: inviteMessage(code, expiresAt: session.inviteExpiresAt)) }
            }
            TextAction(s("solo_show_code")) { Task { await session.showInviteCode() } }.frame(maxWidth: .infinity).padding(.top, 4)
        }
        .padding(20).background(Theme.surface, in: .rect(cornerRadius: 24))
    }
}

private struct WaitingForKey: View {
    @State private var sharing: Shared?
    var body: some View {
        VStack(spacing: 14) {
            Spacer()
            ProgressView().controlSize(.large).tint(Theme.warm).frame(width: 92, height: 92).background(Theme.warmContainer, in: .circle)
            Text(s("waiting_key_title")).font(.title2.weight(.heavy)).accessibilityAddTraits(.isHeader)
            Text(s("waiting_key_body")).font(.subheadline).foregroundStyle(Theme.secondary)
            Button(s("waiting_key_ask")) { sharing = Shared(text: s("waiting_key_nudge")) }.buttonStyle(.wide(.tonal)).padding(.top, 6)
            Spacer()
        }
        .multilineTextAlignment(.center).padding(.horizontal, 36).frame(maxWidth: .infinity).share($sharing)
    }
}

// MARK: - Borrado del grupo en curso
struct PendingDestroyView: View {
    @Environment(Session.self) private var session
    @State private var now = Date()
    var body: some View {
        let left = secondsLeft(until: session.vault?.destroyAt ?? 0, now: now)
        let mine = session.vault?.destroyedBy == session.myUserId
        VStack(spacing: 16) {
            Spacer()
            Text(left > 0 ? String(left) : s("destroy_deleting")).font(.system(size: left > 0 ? 72 : 34, weight: .heavy)).monospacedDigit().foregroundStyle(Theme.error)
            Text(s(mine ? "destroy_mine" : "destroy_theirs")).font(.subheadline).foregroundStyle(Theme.secondary).multilineTextAlignment(.center).padding(.horizontal, 12)
            if let e = session.error { ErrorText(e) }
            Spacer()
            if mine { AsyncButton(s("destroy_cancel")) { await session.cancelDestroy() } }
        }
        .padding(.horizontal, 24).padding(.vertical, 16).frame(maxWidth: .infinity).screen()
        .task { while !Task.isCancelled { now = Date(); try? await Task.sleep(for: .seconds(1)) } }
        .task { while !Task.isCancelled { await session.refresh(); try? await Task.sleep(for: .seconds(3)) } }
    }
}
