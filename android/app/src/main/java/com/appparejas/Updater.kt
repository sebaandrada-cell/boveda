package com.appparejas

import android.app.Activity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Avisa dentro de la app cuando Google Play ya tiene una versión nueva, sin esperar a la actualización
 * automática de la tienda. Actualización flexible: se descarga en segundo plano y la persona decide cuándo reiniciar.
 * Si la app no vino de Play (instalada a mano) simplemente no hay aviso.
 */
class Updater(activity: Activity) {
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

    /** Pregunta a Play; se llama al volver a la app. */
    fun check() {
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
            else -> {}
        }
    }
}
