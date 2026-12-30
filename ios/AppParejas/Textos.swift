// Textos.swift — Textos de la app en el idioma del teléfono. Las tablas salen de los strings.xml de Android
// (herramientas/textos.py), así que las claves son las mismas que allí.

import Foundation

/// Texto con esa clave. Los huecos (%1$@, %2$ld) se rellenan con `args`.
func s(_ key: String, _ args: CVarArg...) -> String {
    let text = Bundle.main.localizedString(forKey: key, value: nil, table: nil)
    return args.isEmpty ? text : String(format: text, arguments: args)
}

/// Texto que cambia con la cantidad: «clave_one» o «clave_other». La cantidad es el primer hueco.
func plural(_ key: String, _ n: Int, _ args: CVarArg...) -> String {
    let text = Bundle.main.localizedString(forKey: key + (n == 1 ? "_one" : "_other"), value: nil, table: nil)
    return String(format: text, arguments: [n] + args)
}

extension InviteError {
    var text: String {
        switch self {
        case .full: s("invite_err_full")
        case .session: s("invite_err_session")
        case .notFound: s("invite_err_not_found")
        case .network: s("invite_err_network")
        }
    }
}

extension ReportReason {
    var text: String {
        switch self {
        case .minor: s("report_minor")
        case .consent: s("report_consent")
        case .harassment: s("report_harassment")
        case .illegal: s("report_illegal")
        case .other: s("report_other")
        }
    }
}

extension UploadResult {
    /// Por qué se paró una subida (ver `Sending.stopped`).
    var text: String {
        switch self {
        case .keyChanged: s("key_changed_retry")
        case .groupFull: s("upload_group_full")
        case .tooMany: s("upload_too_many")
        default: s("upload_failed")
        }
    }
}

/// Fallo de red explicado para la persona. Si no es uno conocido, añade el código técnico, corto.
func networkMessage(_ error: Error) -> String {
    switch (error as? URLError)?.code {
    case .cannotFindHost?, .dnsLookupFailed?: s("net_dns")
    case .secureConnectionFailed?, .serverCertificateUntrusted?, .serverCertificateHasBadDate?, .serverCertificateNotYetValid?,
         .serverCertificateHasUnknownRoot?: s("net_tls")
    case .cannotConnectToHost?: s("net_connect")
    case .timedOut?: s("net_timeout")
    case .notConnectedToInternet?, .networkConnectionLost?: s("net_generic")
    default: s("net_generic") + " " + s("google_detail", String(String(describing: error).prefix(160)))
    }
}

/// «Hoy», «Ayer» o «Sábado, 26 de diciembre».
func dayLabel(_ day: Date, today: Date, calendar: Calendar = .current) -> String {
    switch Timeline.kind(day, today: today, calendar: calendar) {
    case .today: return s("day_today")
    case .yesterday: return s("day_yesterday")
    case .date:
        let f = DateFormatter()
        f.setLocalizedDateFormatFromTemplate(calendar.isDate(day, equalTo: today, toGranularity: .year) ? "EEEEdMMMM" : "EEEEdMMMMyyyy")
        let t = f.string(from: day)
        return t.prefix(1).uppercased() + t.dropFirst()
    }
}

/// La hora, como la enseña el teléfono (12 o 24 horas).
func timeLabel(_ date: Date) -> String { date.formatted(date: .omitted, time: .shortened) }

/// «Caduca el 4 de enero.» Si el servidor no dice la fecha, el plazo.
func inviteExpiry(_ expiresAt: Double?) -> String {
    guard let expiresAt else { return s("invite_expires_unknown") }
    return s("invite_expires", Date(timeIntervalSince1970: expiresAt / 1000).formatted(.dateTime.day().month(.wide)))
}

/// Mensaje que se manda al invitar: con enlace o, si el código es corto (sin clave), con el código.
func inviteMessage(_ code: String, expiresAt: Double?) -> String {
    (InviteKey.link(code).map { s("invite_share_link", $0) } ?? s("invite_share_text", code)) + " " + inviteExpiry(expiresAt)
}
