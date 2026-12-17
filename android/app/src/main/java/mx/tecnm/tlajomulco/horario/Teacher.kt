package mx.tecnm.tlajomulco.horario

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Abre el lector de QR de Google y registra la entrada con el token del aula. */
fun scanQR(context: Context, store: Store) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { code -> code.rawValue?.let { store.markAttendance(qrToken(it)) } }
        .addOnFailureListener { store.alert = "No se pudo abrir el lector de QR: ${it.message}" }
}

/** Hoy (con su semana en el selector de días) y sus grupos. */
@Composable
fun TeacherHome(store: Store) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(bottomBar = {
        NavigationBar {
            NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.CalendarMonth, null) }, label = { Text("Hoy") })
            NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Groups, null) }, label = { Text("Grupos") })
        }
    }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
            AnimatedContent(tab, label = "pestaña") { if (it == 0) ScheduleScreen(store) else GroupsScreen(store) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(store: Store) {
    var open by remember { mutableStateOf<Subject?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AnimatedContent(open, label = "grupo") { selected ->
        if (selected != null) {
            ClassDetail(store, selected) { open = null }
        } else {
            Scaffold(topBar = { TopAppBar(title = { Text("Grupos", fontWeight = FontWeight.Bold) }, actions = { AccountButton(store) }) }) { pad ->
                PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; store.sync(); refreshing = false } },
                                 modifier = Modifier.padding(pad).fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(store.classes, key = { it.id }) { c -> SubjectRow(c, modifier = Modifier.card { open = c }) }
                        if (store.classes.isEmpty()) item {
                            Text("El administrador aún no te asigna clases.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassDetail(store: Store, subject: Subject, onBack: () -> Unit) {
    var students by remember { mutableStateOf(listOf<Profile>()) }
    var writingNotice by remember { mutableStateOf(false) }
    var writingHomework by remember { mutableStateOf(false) }
    val notices = store.notices.filter { it.claseId == subject.id }
    val homework = store.tasks.filter { it.school && it.subjectId == subject.id }.sortedBy { it.due }

    BackHandler(onBack = onBack)
    LaunchedEffect(subject.id) { students = runCatching { store.students(subject.id) }.getOrDefault(emptyList()) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(subject.name + (subject.group?.let { " · $it" } ?: ""), fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = {
                IconButton(onClick = { writingNotice = true }) { Icon(Icons.Filled.Campaign, "Aviso") }
                IconButton(onClick = { writingHomework = true }) { Icon(Icons.Filled.AddTask, "Tarea") }
            },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SectionTitle("Horario") }
            item { Text(scheduleSummary(subject.slots)) }

            item { SectionTitle("Avisos") }
            if (notices.isEmpty()) item { Text("Sin avisos", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(notices, key = { it.id }) { n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NoticeCard(n, null, Modifier.weight(1f))
                    IconButton(onClick = { store.launch { store.deleteNotice(n.id) } }) { Icon(Icons.Filled.Delete, "Borrar aviso") }
                }
            }

            item { SectionTitle("Tareas") }
            if (homework.isEmpty()) item { Text("Sin tareas", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(homework, key = { it.id }) { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title)
                        Text("Entrega: ${dueText(t.due)}", style = MaterialTheme.typography.labelSmall,
                             color = if (t.due < System.currentTimeMillis()) T.c.danger else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { store.launch { store.deleteHomework(t.id) } }) { Icon(Icons.Filled.Delete, "Borrar tarea") }
                }
            }

            item { SectionTitle("Alumnos (${students.size})") }
            items(students) { p ->
                Row {
                    Text(p.nombre, Modifier.weight(1f))
                    p.numControl?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }

    if (writingNotice) NoticeForm(store, setOf(subject.id)) { writingNotice = false }
    if (writingHomework) HomeworkForm(store, setOf(subject.id)) { writingHomework = false }
}

/** Elige a qué clases (grupos) va algo. Plegado solo muestra el resumen ("Para: BD · 5A"). */
@Composable
fun ClassPicker(store: Store, picked: Set<String>, onChange: (Set<String>) -> Unit) {
    var open by remember { mutableStateOf(picked.isEmpty()) }
    val names = store.classes.filter { it.id in picked }.map { it.name + (it.group?.let { g -> " · $g" } ?: "") }
    val summary = when (names.size) { 0 -> "Elige a quién"; 1 -> names[0]; else -> "${names.size} grupos" }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(T.c.raised.copy(alpha = 0.6f))) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Para", style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft)
            Spacer(Modifier.width(12.dp))
            Text(summary, fontWeight = FontWeight.SemiBold, color = if (picked.isEmpty()) T.c.danger else T.c.ink,
                 maxLines = 1, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Ocultar grupos" else "Cambiar grupos", tint = T.c.inkSoft)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(bottom = 6.dp)) {
                store.classes.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { onChange(if (c.id in picked) picked - c.id else picked + c.id) }
                            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c.id in picked, { onChange(if (it) picked + c.id else picked - c.id) })
                        Text(c.name + (c.group?.let { " · $it" } ?: ""), color = T.c.ink)
                    }
                }
            }
        }
    }
}

private val kinds = listOf("sin_clase" to "No habrá clase", "tarde" to "Llego tarde", "receso" to "Receso",
                           "cambio_aula" to "Cambio de aula", "mensaje" to "Mensaje")

/** Aviso a los alumnos: primero el tipo, y solo aparece lo que ese tipo necesita. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NoticeForm(store: Store, initial: Set<String>, onClose: () -> Unit) {
    var targets by remember { mutableStateOf(initial) }
    var tipo by remember { mutableStateOf("tarde") }
    var minutes by remember { mutableIntStateOf(10) }
    var date by remember { mutableStateOf(System.currentTimeMillis()) }
    var rooms by remember { mutableStateOf(listOf<RAula>()) }
    var room by remember { mutableStateOf<RAula?>(null) }
    var pickRoom by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var addNote by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val usesMinutes = tipo == "tarde" || tipo == "receso"
    val valid = targets.isNotEmpty() && (tipo != "mensaje" || text.isNotBlank()) && (tipo != "cambio_aula" || room != null)
    val day = Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).toLocalDate()
    // Así lo verán los alumnos.
    val preview = Notice("", "", tipo, day.toString(), if (usesMinutes) minutes else null,
                         text.ifBlank { if (tipo == "mensaje") "Escribe tu mensaje…" else null },
                         if (tipo == "cambio_aula") room?.let { Name(it.nombre) } else null)

    LaunchedEffect(Unit) { rooms = runCatching { store.rooms() }.getOrDefault(emptyList()) }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = T.c.card) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
               verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("¿Qué quieres avisar?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
            // Mosaicos grandes con ícono: se entienden de un vistazo.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 3) {
                kinds.forEach { (k, label) ->
                    val on = tipo == k
                    val bg by animateColorAsState(if (on) T.c.primary else T.c.raised, label = "tipo")
                    Column(
                        Modifier.weight(1f).heightIn(min = 76.dp).clip(RoundedCornerShape(14.dp)).background(bg)
                            .selectable(on, role = Role.RadioButton) { tipo = k }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(noticeIcon(k), null, tint = if (on) T.c.onPrimary else T.c.ink)
                        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                             textAlign = TextAlign.Center, color = if (on) T.c.onPrimary else T.c.ink)
                    }
                }
            }

            // Solo lo que ese aviso necesita.
            AnimatedVisibility(usesMinutes) {
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(if (tipo == "tarde") "¿Cuánto tarde?" else "¿De cuánto es el receso?",
                             style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft, modifier = Modifier.weight(1f))
                        Text("$minutes min", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = T.c.ink)
                    }
                    Slider(
                        value = minutes.toFloat(),
                        onValueChange = {
                            val m = (it / 5).roundToInt() * 5
                            if (m != minutes) { minutes = m; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        },
                        valueRange = 5f..60f, steps = 10,
                    )
                }
            }
            AnimatedVisibility(tipo == "cambio_aula") {
                Box {
                    OutlinedButton(onClick = { pickRoom = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Aula nueva: ${room?.nombre ?: "elige"}")
                    }
                    DropdownMenu(pickRoom, { pickRoom = false }, containerColor = T.c.card) {
                        rooms.forEach { r -> DropdownMenuItem({ Text(r.nombre) }, { room = r; pickRoom = false }) }
                    }
                }
            }
            if (tipo == "mensaje" || addNote) {
                OutlinedTextField(text, { text = it }, label = { Text(if (tipo == "mensaje") "Mensaje" else "Nota (opcional)") },
                                  shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
            }

            ClassPicker(store, targets) { targets = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Día", style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft, modifier = Modifier.weight(1f))
                DateTimeField(date, withTime = false) { date = it }
            }
            if (tipo != "mensaje" && !addNote) {
                TextButton(onClick = { addNote = true }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" Agregar una nota") }
            }

            Text("Tus alumnos verán", style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft)
            NoticeCard(preview, null)

            Button(enabled = valid && !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(52.dp), onClick = {
                scope.launch {
                    busy = true
                    try {
                        store.sendNotice(tipo, targets, day, if (usesMinutes) minutes else null,
                                         if (tipo == "cambio_aula") room?.id else null, text)
                        store.showToast("Aviso enviado")
                        onClose()
                    } catch (e: Exception) { store.alert = e.message }
                    busy = false
                }
            }) { Text("Enviar aviso", fontWeight = FontWeight.SemiBold) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeworkForm(store: Store, initial: Set<String>, onClose: () -> Unit) {
    var targets by remember { mutableStateOf(initial) }
    var title by remember { mutableStateOf("") }
    var due by remember { mutableStateOf(System.currentTimeMillis() + 7 * 86_400_000L) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
               verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Tarea", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(title, { title = it }, label = { Text("Tarea") }, modifier = Modifier.fillMaxWidth())
            Text("Entrega", style = MaterialTheme.typography.labelLarge)
            DateTimeField(due) { due = it }
            ClassPicker(store, targets) { targets = it }
            Button(enabled = title.isNotBlank() && targets.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                scope.launch {
                    busy = true
                    try { store.sendHomework(title.trim(), due, targets); onClose() } catch (e: Exception) { store.alert = e.message }
                    busy = false
                }
            }) { Text("Enviar") }
        }
    }
}

