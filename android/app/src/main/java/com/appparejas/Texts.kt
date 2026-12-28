package com.appparejas

import android.content.Context

/**
 * Texts.kt — Une la lógica pura (Logic.kt, que no conoce Android) con los textos de strings.xml.
 * La lógica devuelve un caso (enum) y aquí se elige el texto en el idioma del teléfono.
 */

fun InviteError.res(): Int = when (this) {
    InviteError.FULL -> R.string.invite_err_full
    InviteError.SESSION -> R.string.invite_err_session
    InviteError.NOT_FOUND -> R.string.invite_err_not_found
    InviteError.NETWORK -> R.string.invite_err_network
}

fun ReportReason.res(): Int = when (this) {
    ReportReason.MINOR -> R.string.report_minor
    ReportReason.CONSENT -> R.string.report_consent
    ReportReason.HARASSMENT -> R.string.report_harassment
    ReportReason.ILLEGAL -> R.string.report_illegal
    ReportReason.OTHER -> R.string.report_other
}

fun UpdateStage.textRes(): Int? = when (this) {
    UpdateStage.NONE -> null
    UpdateStage.AVAILABLE -> R.string.update_available
    UpdateStage.DOWNLOADING -> R.string.update_downloading
    UpdateStage.READY -> R.string.update_ready
}

fun UpdateStage.actionRes(): Int? = when (this) {
    UpdateStage.AVAILABLE -> R.string.update_action
    UpdateStage.READY -> R.string.update_restart
    else -> null
}

/** «Caduca el 4 de enero.» Si el servidor no dice la fecha, el plazo. */
fun inviteExpiry(ctx: Context, expiresAt: Long?): String =
    if (expiresAt == null) ctx.getString(R.string.invite_expires_unknown)
    else ctx.getString(R.string.invite_expires, android.text.format.DateUtils.formatDateTime(ctx, expiresAt,
        android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_NO_YEAR))

/** Mensaje que se manda al invitar: con enlace o, si el código es corto (sin clave), con el código. */
fun inviteMessage(ctx: Context, code: String, expiresAt: Long?): String =
    (InviteKey.link(code)?.let { ctx.getString(R.string.invite_share_link, it) } ?: ctx.getString(R.string.invite_share_text, code)) +
        " " + inviteExpiry(ctx, expiresAt)

/**
 * Fallo de red explicado para la persona. Los casos conocidos llevan un texto claro; el resto
 * añade el nombre técnico del error, corto, para poder diagnosticarlo desde una captura.
 */
fun networkMessage(ctx: Context, e: Throwable): String = when (e) {
    is java.net.UnknownHostException -> ctx.getString(R.string.net_dns)
    is javax.net.ssl.SSLException -> ctx.getString(R.string.net_tls)
    is java.net.ConnectException -> ctx.getString(R.string.net_connect)
    is java.net.SocketTimeoutException -> ctx.getString(R.string.net_timeout)
    else -> ctx.getString(R.string.net_generic) + " " + ctx.getString(R.string.google_detail, e.javaClass.simpleName)
}
