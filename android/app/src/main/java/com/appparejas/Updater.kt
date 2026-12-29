package com.appparejas

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Avisa dentro de la app de que hay una versión nueva.
 * - Si vino de Google Play: lo dice Play, sin esperar a la actualización automática de la tienda. Actualización
 *   flexible: se descarga en segundo plano y la persona decide cuándo reiniciar.
 * - Si se instaló a mano (el APK de GitHub): lo dice nuestro servidor, y el botón abre la página de descarga en el
 *   navegador. La app no descarga ni instala nada por su cuenta. La dirección está fija aquí: no la decide el servidor.
 */
class Updater(private val activity: ComponentActivity) {
    private val mgr = AppUpdateManagerFactory.create(activity)
    private var info: AppUpdateInfo? = null
    var stage by mutableStateOf(UpdateStage.NONE)
        private set

    private val listener = InstallStateUpdatedListener { s ->
        stage = when (s.installStatus()) {
            InstallStatus.PENDING, InstallStatus.DOWNLOADING -> UpdateStage.DOWNLOADING
            InstallStatus.DOWNLOADED -> UpdateStage.READY
            InstallStatus.FAILED, InstallStatus.CANCELED -> UpdateStage.AVAILABLE
            else -> stage
        }
    }

    fun start() { mgr.registerListener(listener) }
    fun stop() { mgr.unregisterListener(listener) }

    private val fromPlay: Boolean = runCatching {
        val pm = activity.packageManager
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(activity.packageName).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(activity.packageName)
    }.getOrNull() == "com.android.vending"

    /** Se llama al volver a la app. */
    fun check() { if (fromPlay) checkPlay() else checkApk() }

    private fun checkApk() {
        if (AppVersion.newer(apkLatest, BuildConfig.VERSION_NAME)) stage = UpdateStage.DOWNLOAD
        val t = SystemClock.elapsedRealtime()
        if (apkAskedAt != 0L && t - apkAskedAt < APK_EVERY_MS) return
        apkAskedAt = t
        activity.lifecycleScope.launch {
            try {
                apkLatest = Api().appLatest()
                stage = if (AppVersion.newer(apkLatest, BuildConfig.VERSION_NAME)) UpdateStage.DOWNLOAD else UpdateStage.NONE
            } catch (e: CancellationException) { apkAskedAt = 0L; throw e }
            catch (_: Exception) { apkAskedAt = 0L }   // sin conexión o con un servidor anterior: a la próxima
        }
    }

    private fun checkPlay() {
        mgr.appUpdateInfo.addOnSuccessListener { i ->
            info = i
            stage = when {
                i.installStatus() == InstallStatus.DOWNLOADED -> UpdateStage.READY
                i.installStatus() == InstallStatus.DOWNLOADING -> UpdateStage.DOWNLOADING
                i.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    i.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> UpdateStage.AVAILABLE
                else -> UpdateStage.NONE
            }
        }
    }

    fun act(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        when (stage) {
            UpdateStage.AVAILABLE -> info?.let {
                runCatching { mgr.startUpdateFlowForResult(it, launcher, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()) }
            }
            UpdateStage.READY -> mgr.completeUpdate()
            UpdateStage.DOWNLOAD -> runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APK_PAGE))) }
            else -> {}
        }
    }

    private companion object {
        const val APK_PAGE = "https://github.com/sebaandrada-cell/boveda/releases/latest"
        const val APK_EVERY_MS = 6 * 60 * 60_000L
        // Fuera de la instancia: al girar la pantalla no se vuelve a preguntar.
        var apkLatest: String? = null
        var apkAskedAt = 0L
    }
}
