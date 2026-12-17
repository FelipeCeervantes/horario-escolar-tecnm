package mx.tecnm.tlajomulco.horario

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val store: Store by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notify.channels(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Fuera del hilo de la pantalla: son decenas de llamadas al sistema y retrasaban el primer dibujo.
        val app = applicationContext
        diskQueue.execute { runCatching { Reminders.schedule(app) } }
        handle(intent)
        setContent { AppTheme { Root(store) } }
        // Con la app a la vista revisa cada minuto si llegó el maestro o hay avisos nuevos.
        // Al mandarla al fondo se detiene (antes seguía consultando al servidor) y al volver empieza de nuevo.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(60_000)
                    store.refreshToday()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    // Sin push por ahora: los avisos se bajan cada vez que se abre la app.
    override fun onResume() {
        super.onResume()
        store.syncOnResume()
    }

    /** horarioescolar://asistencia?t=TOKEN abierto desde la cámara del teléfono. */
    private fun handle(intent: Intent?) {
        val uri = intent?.data ?: return
        // Maestro: registra su llegada. Alumno: marca su asistencia.
        if (uri.host == "asistencia" && store.session != null) store.markAttendance(qrToken(uri.toString()))
    }
}

// MARK: Tema "papel y pizarrón": fondos suaves, nada de blanco ni negro puro. Igual que iOS.

data class Tokens(
    val dark: Boolean,
    val paper: Color, val card: Color, val raised: Color,
    val ink: Color, val inkSoft: Color, val line: Color,
    val primary: Color, val onPrimary: Color,
    val pencil: Color, val danger: Color, val warn: Color,
    val palette: List<Color>,
)

private val light = Tokens(
    dark = false,
    paper = Color(0xFFF3F6F4), card = Color(0xFFFFFFFF), raised = Color(0xFFE7EDEA),
    ink = Color(0xFF1D2925), inkSoft = Color(0xFF56665F), line = Color(0xFFDCE3DF),
    primary = Color(0xFF2D6A5A), onPrimary = Color(0xFFFFFFFF),
    pencil = Color(0xFFE2B13C), danger = Color(0xFFB9483A), warn = Color(0xFFA86A12),
    palette = listOf(0xFF4A78B0, 0xFF3F8A64, 0xFFB97A22, 0xFFB4546F, 0xFF7A5DB0, 0xFF2F8A95, 0xFFB0573F, 0xFF5560AE).map { Color(it) },
)

private val dark = Tokens(
    dark = true,
    paper = Color(0xFF141B18), card = Color(0xFF1E2723), raised = Color(0xFF28332E),
    ink = Color(0xFFE2E9E5), inkSoft = Color(0xFF9FB0A8), line = Color(0xFF33403A),
    primary = Color(0xFF7FC6B0), onPrimary = Color(0xFF0F1F1A),
    pencil = Color(0xFFE8BE57), danger = Color(0xFFE58C7C), warn = Color(0xFFE0AA55),
    palette = listOf(0xFF86A9D6, 0xFF7DC09B, 0xFFDDA85A, 0xFFDD8FA6, 0xFFAE97DA, 0xFF74C0C9, 0xFFDD9079, 0xFF939CDA).map { Color(it) },
)

val LocalTokens = staticCompositionLocalOf { light }

/** Colores del tema actual: `T.c.primary`, `T.c.inkSoft`… */
object T {
    val c: Tokens @Composable get() = LocalTokens.current
}

val onPencil = Color(0xFF2B2100)
const val paletteSize = 8

@Composable
fun subjectColor(i: Int) = T.c.palette[Math.floorMod(i, paletteSize)]

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val t = if (isSystemInDarkTheme()) dark else light
    val scheme = (if (t.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = t.primary, onPrimary = t.onPrimary,
        secondary = t.primary, onSecondary = t.onPrimary,
        secondaryContainer = t.primary.copy(alpha = 0.18f), onSecondaryContainer = t.ink,
        background = t.paper, onBackground = t.ink,
        surface = t.paper, onSurface = t.ink,
        surfaceVariant = t.raised, onSurfaceVariant = t.inkSoft,
        surfaceContainer = t.card, surfaceContainerLow = t.card, surfaceContainerHigh = t.card,
        surfaceContainerHighest = t.raised, surfaceContainerLowest = t.card,
        outline = t.inkSoft, outlineVariant = t.line,
        error = t.danger,
    )
    CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun Root(store: Store) {
    val mode = when {
        store.session == null -> 0
        store.isTeacher -> 1
        else -> 2
    }
    Box(Modifier.fillMaxSize().background(T.c.paper)) {
        Crossfade(mode, label = "modo") {
            when (it) {
                0 -> LoginScreen(store)
                1 -> TeacherHome(store)
                else -> StudentHome(store)
            }
        }
        // Microaviso que baja desde arriba y se va solo.
        AnimatedVisibility(store.toast != null, Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(top = 8.dp),
                           enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            var last by remember { mutableStateOf("") }
            store.toast?.let { last = it }
            Row(
                Modifier.padding(horizontal = 20.dp).shadow(8.dp, CircleShape).background(T.c.card, CircleShape)
                    .border(1.dp, T.c.primary.copy(alpha = 0.35f), CircleShape).clickable { store.toast = null }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.CheckCircle, null, tint = T.c.primary, modifier = Modifier.size(20.dp))
                Text("  $last", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = T.c.ink)
            }
        }
    }
    store.scanResult?.let { ScanResultSheet(it) { store.scanResult = null } }
    store.alert?.let { msg ->
        AlertDialog(
            onDismissRequest = { store.alert = null },
            confirmButton = { TextButton(onClick = { store.alert = null }) { Text("OK") } },
            text = { Text(msg) },
            containerColor = T.c.card,
        )
    }
}

/** Lo que ve el maestro al escanear: palomita grande o el motivo por el que no se pudo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanResultSheet(result: ScanResult, onClose: () -> Unit) {
    val pop = remember { Animatable(0.3f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(result) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 300f))
    }
    ModalBottomSheet(onClose, containerColor = T.c.paper) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
               horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (result.ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null,
                 tint = if (result.ok) T.c.primary else T.c.danger,
                 modifier = Modifier.size(88.dp).scale(pop.value).alpha(pop.value.coerceIn(0f, 1f)))
            Text(result.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = T.c.ink)
            Text(result.detail, textAlign = TextAlign.Center, color = T.c.inkSoft)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onClose, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Listo", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Campo con etiqueta visible arriba (no solo el texto gris de ejemplo). */
@Composable
fun LabeledField(
    title: String, value: String, onChange: (String) -> Unit, placeholder: String,
    hint: String? = null, keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false, error: String? = null,
) {
    var visible by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            Text(title, style = MaterialTheme.typography.labelLarge, color = T.c.ink, modifier = Modifier.weight(1f))
            hint?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft) }
        }
        TextField(
            value, onChange, singleLine = true, placeholder = { Text(placeholder) },
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
            visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = if (password) {
                {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                             if (visible) "Ocultar contraseña" else "Mostrar contraseña")
                    }
                }
            } else null,
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = T.c.raised, unfocusedContainerColor = T.c.raised,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = T.c.ink, unfocusedTextColor = T.c.ink,
                focusedPlaceholderColor = T.c.inkSoft, unfocusedPlaceholderColor = T.c.inkSoft,
            ),
            isError = error != null,
            modifier = Modifier.fillMaxWidth(),
        )
        // El error va junto al campo, no solo arriba o abajo de todo el formulario.
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = T.c.danger) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(store: Store) {
    var signup by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }   // los errores se muestran después del primer intento
    var name by remember { mutableStateOf("") }
    var control by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // texto, ¿es error?
    val scope = rememberCoroutineScope()

    val mail = email.trim().lowercase()
    val emailError = if (tried && !validEmail(mail)) "Escribe tu correo completo, por ejemplo tucorreo$SCHOOL_DOMAIN" else null
    val passwordError = if (tried && signup && password.length < MIN_PASSWORD) "Mínimo $MIN_PASSWORD caracteres" else null
    // Avisa en cuanto la confirmación ya es tan larga como la contraseña y no coincide (no a media escritura).
    val confirmError = if (signup && confirm.isNotEmpty() && confirm != password && (tried || confirm.length >= password.length))
        "Las contraseñas no coinciden" else null
    val filled = mail.isNotEmpty() && password.isNotEmpty() && (!signup || (name.isNotBlank() && confirm.isNotEmpty()))

    fun submit() = scope.launch {
        tried = true
        if (!validEmail(mail) || signup && (password.length < MIN_PASSWORD || confirm != password)) return@launch
        busy = true
        try {
            if (signup) {
                if (!store.signUp(mail, password, name.trim(), control.trim())) {
                    signup = false
                    message = "Te enviamos un correo para confirmar tu cuenta. Confírmalo y luego entra." to false
                }
            } else {
                store.signIn(mail, password)
            }
        } catch (e: Exception) {
            message = (e.message ?: "Algo salió mal") to true
        }
        busy = false
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally,
               verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Spacer(Modifier.height(24.dp))
            Box(Modifier.size(84.dp).background(T.c.primary, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.EventAvailable, null, tint = T.c.onPrimary, modifier = Modifier.size(40.dp))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Horario Escolar", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
                Text("TecNM · Tlajomulco", style = MaterialTheme.typography.titleSmall, color = T.c.inkSoft)
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(false to "Entrar", true to "Crear cuenta").forEachIndexed { i, (v, label) ->
                    SegmentedButton(
                        selected = signup == v, onClick = { signup = v; message = null; tried = false; confirm = "" },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        colors = SegmentedButtonDefaults.colors(activeContainerColor = T.c.primary, activeContentColor = T.c.onPrimary,
                                                                inactiveContainerColor = T.c.card, inactiveContentColor = T.c.ink),
                        icon = {},
                    ) { Text(label, fontWeight = FontWeight.SemiBold) }
                }
            }

            Column(
                Modifier.fillMaxWidth().background(T.c.card, RoundedCornerShape(22.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AnimatedVisibility(signup) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        LabeledField("Nombre completo", name, { name = it }, "Como aparece en tu credencial")
                        LabeledField("Número de control", control, { control = it }, "Ej. 21240123", hint = "Solo alumnos",
                                     keyboard = KeyboardType.Number)
                    }
                }
                LabeledField("Correo institucional", email, { email = it }, "tucorreo$SCHOOL_DOMAIN",
                             keyboard = KeyboardType.Email, error = emailError)
                LabeledField("Contraseña", password, { password = it }, "Contraseña",
                             hint = if (signup) "Mínimo $MIN_PASSWORD caracteres" else null, password = true, error = passwordError)
                AnimatedVisibility(signup) {
                    LabeledField("Confirmar contraseña", confirm, { confirm = it }, "Escríbela otra vez",
                                 password = true, error = confirmError)
                }
            }

            message?.let { (text, isError) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (isError) Icons.Filled.ErrorOutline else Icons.Filled.MarkEmailRead, null,
                         tint = if (isError) T.c.danger else T.c.primary, modifier = Modifier.size(18.dp))
                    Text("  $text", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                         color = if (isError) T.c.danger else T.c.primary)
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { submit() }, enabled = filled && !busy, shape = RoundedCornerShape(14.dp),
                       modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = T.c.onPrimary, strokeWidth = 2.dp)
                    else Text(if (signup) "Crear cuenta" else "Entrar", fontWeight = FontWeight.SemiBold)
                }
                if (!signup) {
                    TextButton(enabled = mail.isNotEmpty(), onClick = {
                        scope.launch {
                            if (!validEmail(mail)) {
                                message = "Escribe tu correo institucional completo para recuperar tu contraseña." to true
                                return@launch
                            }
                            message = try {
                                store.resetPassword(mail)
                                "Si el correo existe, te llegó un enlace para cambiar tu contraseña." to false
                            } catch (e: Exception) { (e.message ?: "Algo salió mal") to true }
                        }
                    }) { Text("Olvidé mi contraseña") }
                }
                val uri = LocalUriHandler.current
                if (signup) {
                    Text("Al crear tu cuenta aceptas el aviso de privacidad.", style = MaterialTheme.typography.bodySmall,
                         color = T.c.inkSoft, textAlign = TextAlign.Center)
                }
                TextButton(onClick = { uri.openUri(PRIVACY_URL) }) {
                    Text("Aviso de privacidad", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
