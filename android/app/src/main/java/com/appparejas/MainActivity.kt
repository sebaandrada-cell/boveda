package com.appparejas

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource

/**
 * MainActivity — entrada de la app Android.
 *
 * Seguridad clave: FLAG_SECURE bloquea capturas de pantalla, grabación y la vista previa
 * en el conmutador de apps para TODA la app. A diferencia de iOS, en Android sí se puede
 * impedir la captura (no es 100% en todos los equipos antiguos, pero eleva mucho la barrera).
 */

// Paleta propia: noche profunda + menta (acción principal) + acentos azul y dorado.
// Con un colorScheme propio y un Surface raíz, TODO el texto toma un color legible por defecto
// (antes el título quedaba casi invisible porque sin Surface el texto caía a negro).
private val AppColors = darkColorScheme(
    primary            = Color(0xFF5FD3B0),  // menta (acción principal)
    onPrimary          = Color(0xFF07261D),
    primaryContainer   = Color(0xFF1F4A3E),
    onPrimaryContainer = Color(0xFFCFF5E8),
    secondary          = Color(0xFF9DB8FF),
    onSecondary        = Color(0xFF0E1D44),
    secondaryContainer = Color(0xFF25303A),  // botones secundarios (Galería); sin esto salen morados
    onSecondaryContainer = Color(0xFFDCE6EA),
    tertiary           = Color(0xFFF2C265),
    onTertiary         = Color(0xFF3A2600),
    background         = Color(0xFF0D1012),  // casi negro, frío
    onBackground       = Color(0xFFF2F4F3),
    surface            = Color(0xFF161B1F),
    onSurface          = Color(0xFFF2F4F3),
    surfaceVariant     = Color(0xFF1E252A),
    onSurfaceVariant   = Color(0xFF98A4AA),  // texto secundario (contraste >6:1 sobre surface)
    surfaceContainer     = Color(0xFF1E252A),  // menús
    surfaceContainerHigh = Color(0xFF1E252A),  // diálogos
    outline            = Color(0xFF33404A),
    error              = Color(0xFFFF9C8F),
    onError            = Color(0xFF3A0A12),
    errorContainer     = Color(0xFF2B1816),
    onErrorContainer   = Color(0xFFFFD3CC),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp) ,   // campos de texto
    small      = RoundedCornerShape(8.dp),
    medium     = RoundedCornerShape(10.dp),
    large      = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(16.dp),   // diálogos y hojas
)

/** Sin el espacio extra entre letras que trae Material 3 por defecto. */
private val AppType = Typography().run {
    copy(titleLarge = titleLarge.copy(letterSpacing = 0.sp), bodyLarge = bodyLarge.copy(letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp), bodySmall = bodySmall.copy(letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(letterSpacing = 0.sp))
}

class MainActivity : FragmentActivity() {  // FragmentActivity: requerido por BiometricPrompt
    private lateinit var updater: Updater

    override fun onStart() { super.onStart(); NewsAlerts.visible = true; NewsAlerts.clear(this); updater.start() }
    override fun onStop() { NewsAlerts.visible = false; updater.stop(); super.onStop() }
    override fun onResume() { super.onResume(); updater.check() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); takeInvite(intent) }

    /** boveda://invite/CÓDIGO, desde el botón de la página de invitación. La app pregunta antes de entrar en el grupo. */
    private fun takeInvite(intent: Intent) {
        val uri = intent.data ?: return
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != "boveda" || uri.host != "invite") return
        InviteKey.find(uri.lastPathSegment ?: "")?.let { InviteLink.pending = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Borde a borde en todas las versiones (Android 15+ lo impone con targetSdk 35+; así se
        // ve igual en las anteriores). La app es siempre oscura: iconos claros en las barras.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        // Bloquea capturas, grabación de pantalla y preview en multitarea.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        updater = Updater(this)
        // Solo la primera vez: ni al recrear la pantalla ni al volver desde «recientes» se repite un enlace ya atendido.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) takeInvite(intent)

        setContent {
            MaterialTheme(colorScheme = AppColors, shapes = AppShapes, typography = AppType) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(Modifier.fillMaxSize()) {
                        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
                        // La franja de actualización va arriba del todo: se separa de la barra de estado
                        // y, si se muestra, las pantallas de abajo ya no vuelven a sumar ese margen.
                        val topInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                        val msg = updater.stage.textRes()
                        if (msg != null) {
                            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                                StatusStrip(stringResource(msg), MaterialTheme.colorScheme.primary,
                                    updater.stage.actionRes()?.let { stringResource(it) }) { updater.act(launcher) }
                            }
                        }
                        Box(Modifier.weight(1f).then(if (msg != null) Modifier.consumeWindowInsets(topInsets) else Modifier)) { AppRoot() }
                    }
                }
            }
        }
    }
}
