// News.swift — Avisos sin contenido (opcionales). El iPhone abre la app en segundo plano cuando él decide y esta pregunta al
// servidor si hay algo nuevo, sin pasar por el servicio de avisos de Apple. El aviso dice «Hay novedades» y nada más.
//
// Pregunta con una llave aparte (GET /news), no con la sesión: renovar la sesión en segundo plano gasta el refresh token y, si
// se corta a medias, la cerraría.

import UIKit
import BackgroundTasks
import UserNotifications

/// La tarea se registra aquí y no con `.backgroundTask` de SwiftUI, que la registra tarde y cierra la app en algunas
/// versiones de iOS (https://developer.apple.com/forums/thread/775182).
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_: UIApplication, didFinishLaunchingWithOptions _: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        NewsAlerts.register()
        return true
    }
}

@MainActor
enum NewsAlerts {
    private static let taskId = "com.appparejas.app.news"      // también en project.yml
    private static let noticeId = "news"

    /// La app está en pantalla: lo nuevo ya se ve y no hace falta avisar.
    static var visible: Bool { UIApplication.shared.applicationState != .background }

    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskId, using: .main) { task in
            MainActor.assumeIsolated {
                schedule()                                     // cada petición vale para una vez
                let work = Task { await check(); task.setTaskCompleted(success: !Task.isCancelled) }
                task.expirationHandler = { work.cancel() }
            }
        }
    }
    /// Pide que se mire dentro de media hora o más. El simulador no lo admite.
    static func schedule() {
        let r = BGAppRefreshTaskRequest(identifier: taskId)
        r.earliestBeginDate = Date(timeIntervalSinceNow: News.every)
        try? BGTaskScheduler.shared.submit(r)
    }
    static func cancel() { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskId); clear() }
    /// Quita el aviso: ya se ha abierto la app.
    static func clear() { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [noticeId]) }

    static func denied() async -> Bool { await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .denied }
    /// La primera vez pregunta el iPhone; después contesta lo que se eligió.
    static func askPermission() async -> Bool { (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false }

    /// Mira si hay algo nuevo y avisa. Devuelve si ha avisado.
    @discardableResult
    static func check(visible: Bool? = nil) async -> Bool {
        struct Latest: Decodable { let latest: Double }
        let token: String
        do { guard let t = try Keychain.read(.news) else { cancel(); return false }; token = t } catch { return false }
        guard let r = try? await API(token: token).send("GET", "/news"), (try? Keychain.read(.news)) == token else { return false }
        if r.code == 401 { try? Keychain.write(nil, .news); cancel(); return false }   // la app pide otra al abrirse, si la sesión sigue
        guard r.code == 200, let latest = try? JSONDecoder().decode(Latest.self, from: r.data).latest,
              News.tell(latest, told: UserDefaults.standard.double(forKey: "news_told"), visible: visible ?? Self.visible) else { return false }
        UserDefaults.standard.set(latest, forKey: "news_told")
        let c = UNMutableNotificationContent()
        c.body = s("news_notice"); c.sound = .default
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: noticeId, content: c, trigger: nil))
        return true
    }
}
