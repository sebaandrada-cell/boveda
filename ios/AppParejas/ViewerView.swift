// ViewerView.swift — Las fotos a pantalla completa. Deslizando se pasa a la siguiente, en el orden del grupo.
//
// Cada foto tapada pide su «Ver foto»; hasta entonces ni se descarga ni se descifra. Con todas destapadas se pasan sin tapar,
// menos las nuevas: «Ver foto» es también lo que las acepta. No hay guardar ni compartir, a propósito.

import SwiftUI

struct ViewerView: View {
    let allUncovered: Bool
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    @Environment(\.isSceneCaptured) private var captured
    @State private var current: String?
    @State private var opened: Set<String> = []
    @State private var zoomed = false
    @State private var reporting: Item?

    init(start: String, allUncovered: Bool) { self.allUncovered = allUncovered; _current = State(initialValue: start) }

    private func covered(_ item: Item) -> Bool { !opened.contains(item.id) && !(allUncovered && item.status == "shared") }

    var body: some View {
        let photos = Timeline.sorted(session.items)
        let item = photos.first { $0.id == current } ?? photos.first
        ZStack {
            Color.black.ignoresSafeArea()
            ScrollView(.horizontal) {
                LazyHStack(spacing: 0) {
                    ForEach(photos) { p in
                        page(p).containerRelativeFrame([.horizontal, .vertical]).id(p.id)
                    }
                }.scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging).scrollPosition(id: $current).scrollIndicators(.hidden).scrollDisabled(zoomed).ignoresSafeArea()
            if let item {
                VStack(spacing: 0) {
                    bar(item, photos)
                    Spacer()
                    caption(item)
                }
            }
        }
        .foregroundStyle(.white)
        .onChange(of: photos.map(\.id), initial: true) { old, ids in
            if ids.isEmpty { dismiss(); return }
            // La que se miraba ya no está: se pasa a la que ocupa su sitio.
            if let c = current, !ids.contains(c) { current = ids[min(old.firstIndex(of: c) ?? 0, ids.count - 1)] }
        }
        .onChange(of: current) { zoomed = false }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.userDidTakeScreenshotNotification)) { _ in
            if let item, !covered(item) { session.reportScreenshot() }
        }
        .sheet(item: $reporting) { i in
            ReportSheet(itemId: i.id, userId: i.uploader, who: session.uploader(i.uploader)) { dismiss() }
        }
    }

    @ViewBuilder private func page(_ item: Item) -> some View {
        if captured {
            Text(s("viewer_captured")).multilineTextAlignment(.center).padding(32)
        } else if covered(item) {
            VStack(spacing: 18) {
                Text(s("viewer_covered")).multilineTextAlignment(.center)
                Button(s("viewer_show")) { opened.insert(item.id) }.buttonStyle(.main).fixedSize()
            }.padding(32)
        } else { FullPhoto(item: item) { zoomed = $0 } }
    }

    private func bar(_ item: Item, _ photos: [Item]) -> some View {
        HStack {
            Button { dismiss() } label: { Image(systemName: "xmark").font(.title3).frame(width: 44, height: 44).contentShape(.rect) }
                .buttonStyle(.plain).accessibilityLabel(s("close"))
            Spacer()
            if photos.count > 1 { Text(s("viewer_position", (photos.firstIndex(of: item) ?? 0) + 1, photos.count)).font(.subheadline).foregroundStyle(soft) }
        }
        .padding(.leading, 8).padding(.trailing, 20).background(Color.black.opacity(0.7).ignoresSafeArea(edges: .top))
    }

    /// De quién es y cuándo llegó; debajo, al alcance del pulgar, denunciar y borrar.
    private func caption(_ item: Item) -> some View {
        let at = item.date.map { dayLabel($0, today: Date()) + ", " + timeLabel($0) }
        return VStack(alignment: .leading, spacing: 0) {
            Text([session.uploader(item.uploader), at].compactMap { $0 }.joined(separator: " · ")).font(.subheadline)
            if !covered(item), !captured { Text(s("viewer_hint")).font(.footnote).foregroundStyle(soft).padding(.top, 2) }
            Hairline(color: Color(hex: 0x3A3F42)).padding(.top, 10)
            HStack {
                if item.uploader != session.myUserId { action(s("report"), soft) { reporting = item } }
                Spacer()
                action(s("viewer_delete"), Theme.error) { Task { await session.deleteItem(item.id) }; dismiss() }
            }
        }
        .padding(.horizontal, 20).padding(.top, 12).background(Color.black.opacity(0.7).ignoresSafeArea(edges: .bottom))
    }
    private var soft: Color { Color(hex: 0xCCCCCC) }
    private func action(_ title: String, _ color: Color, _ run: @escaping () -> Void) -> some View {
        Button(action: run) { Text(title).foregroundStyle(color).frame(minHeight: 48).contentShape(.rect) }.buttonStyle(.plain)
    }
}

/// Una foto destapada. Si aún era nueva, primero la acepta.
private struct FullPhoto: View {
    let item: Item
    let onZoom: (Bool) -> Void
    @Environment(Session.self) private var session
    @State private var image: UIImage?
    @State private var problem: String?

    var body: some View {
        Group {
            if let image { ZoomView(image: image, onZoom: onZoom) }
            else if let problem { Text(problem).font(.subheadline).foregroundStyle(Theme.error).multilineTextAlignment(.center).padding(24) }
            else {
                VStack(spacing: 14) {
                    ProgressView().tint(.white)
                    Text(s("viewer_decrypting")).font(.footnote).foregroundStyle(Color(hex: 0xCCCCCC))
                }
            }
        }
        .task(id: item.status) {
            guard image == nil else { return }
            problem = nil
            if item.status != "shared" {
                await session.confirm(item.id)          // al aceptarla cambia su estado y esto vuelve a empezar
                if !Task.isCancelled, session.items.first(where: { $0.id == item.id })?.status != "shared" { problem = s("viewer_err_content") }
                return
            }
            guard let data = await session.content(item) else { if !Task.isCancelled { problem = s("viewer_err_content") }; return }
            image = await inBackground { UIImage(data: data)?.preparingForDisplay() }
            if image == nil { problem = s("viewer_err_decode") }
        }
    }
}

/// Zoom con pellizco, arrastre y doble toque.
private struct ZoomView: UIViewRepresentable {
    let image: UIImage
    let onZoom: (Bool) -> Void

    final class Zoomer: UIScrollView, UIScrollViewDelegate {
        let photo = UIImageView()
        var onZoom: ((Bool) -> Void)?
        override func layoutSubviews() {
            super.layoutSubviews()
            if zoomScale == 1, photo.frame.size != bounds.size { photo.frame = CGRect(origin: .zero, size: bounds.size); contentSize = bounds.size }
        }
        func viewForZooming(in _: UIScrollView) -> UIView? { photo }
        func scrollViewDidZoom(_: UIScrollView) { onZoom?(zoomScale > 1.01) }
        @objc func doubleTap(_ g: UITapGestureRecognizer) {
            guard zoomScale <= 1.01 else { setZoomScale(1, animated: true); return }
            let p = g.location(in: photo), size = CGSize(width: bounds.width / 2.5, height: bounds.height / 2.5)
            zoom(to: CGRect(x: p.x - size.width / 2, y: p.y - size.height / 2, width: size.width, height: size.height), animated: true)
        }
    }
    func makeUIView(context: Context) -> Zoomer {
        let z = Zoomer()
        z.delegate = z; z.minimumZoomScale = 1; z.maximumZoomScale = 5
        z.showsHorizontalScrollIndicator = false; z.showsVerticalScrollIndicator = false; z.contentInsetAdjustmentBehavior = .never
        z.photo.contentMode = .scaleAspectFit; z.photo.image = image; z.addSubview(z.photo)
        z.photo.isAccessibilityElement = true; z.photo.accessibilityLabel = s("viewer_photo_desc"); z.photo.accessibilityTraits = .image
        let tap = UITapGestureRecognizer(target: z, action: #selector(Zoomer.doubleTap)); tap.numberOfTapsRequired = 2
        z.addGestureRecognizer(tap)
        return z
    }
    func updateUIView(_ z: Zoomer, context: Context) { z.onZoom = onZoom }
}
