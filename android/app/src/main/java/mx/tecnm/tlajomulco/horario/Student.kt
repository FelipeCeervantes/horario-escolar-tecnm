package mx.tecnm.tlajomulco.horario

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
fun StudentHome(store: Store) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(bottomBar = {
        NavigationBar {
            NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.CalendarMonth, null) }, label = { Text("Horario") })
            NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.MenuBook, null) }, label = { Text("Materias") })
            // Contador: pendientes atrasadas o que vencen en las próximas 48 horas.
            val urgent = store.tasks.count { !it.done && it.due < System.currentTimeMillis() + 2 * 86_400_000L }
            NavigationBarItem(tab == 2, { tab = 2 }, {
                BadgedBox(badge = { if (urgent > 0) Badge { Text("$urgent") } }) { Icon(Icons.Filled.Checklist, null) }
            }, label = { Text("Tareas") })
        }
    }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
            AnimatedContent(tab, label = "pestaña") {
                when (it) {
                    0 -> ScheduleScreen(store)
                    1 -> SubjectsScreen(store)
                    else -> TasksScreen(store)
                }
            }
        }
    }
}

@Composable
fun AccountButton(store: Store) {
    var open by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.AccountCircle, "Cuenta") }
        DropdownMenu(open, { open = false }) {
            store.session?.profile?.let { p ->
                DropdownMenuItem({ Text(p.nombre, fontWeight = FontWeight.Bold) }, {}, enabled = false)
                p.numControl?.let { DropdownMenuItem({ Text("No. de control $it") }, {}, enabled = false) }
                HorizontalDivider()
            }
            DropdownMenuItem({ Text("Aviso de privacidad") }, { open = false; uri.openUri(PRIVACY_URL) })
            DropdownMenuItem({ Text("Cerrar sesión") }, { open = false; store.signOut() })
            HorizontalDivider()
            DropdownMenuItem({ Text("Eliminar mi cuenta", color = T.c.danger) }, { open = false; deleting = true })
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            containerColor = T.c.card,
            title = { Text("¿Eliminar tu cuenta?") },
            text = {
                Text("Se borran tu cuenta, tus clases inscritas y lo que guardaste en este teléfono. " +
                     "Los registros de asistencia de la escuela se conservan sin tu nombre. No se puede deshacer.")
            },
            confirmButton = {
                TextButton(onClick = { deleting = false; store.launch { store.deleteAccount() } }) {
                    Text("Eliminar cuenta", color = T.c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } },
        )
    }
}

// MARK: - Materias

@Composable
fun SubjectRow(s: Subject, pending: Int = 0, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Box(Modifier.size(40.dp).background(subjectColor(s.color), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text(s.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name + (s.group?.let { " · $it" } ?: ""), fontWeight = FontWeight.SemiBold)
            Text(if (s.slots.isEmpty()) "Sin horario" else scheduleSummary(s.slots),
                 style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.teacher?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (pending > 0) {
            Text("$pending", color = T.c.onPrimary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                 modifier = Modifier.background(T.c.primary, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        trailing()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubjectsScreen(store: Store) {
    var editing by remember { mutableStateOf<Subject?>(null) }
    var joining by remember { mutableStateOf(false) }
    var dropping by remember { mutableStateOf<Subject?>(null) }
    var menu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var course by remember { mutableStateOf<TecCourse?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var searchingCourses by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun pending(s: Subject) = store.tasks.count { it.subjectId == s.id && !it.done }

    // Las materias de TecTlajo se abren dentro de la app: contenido, foros, trabajos y calificaciones.
    course?.let { CourseScreen(store, it) { course = null }; return }
    if (choosing) { OtherCoursesScreen(store) { choosing = false }; return }
    if (searchingCourses) { CourseSearchScreen(store) { searchingCourses = false }; return }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Materias", fontWeight = FontWeight.Bold) }, navigationIcon = { AccountButton(store) }, actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.Add, "Agregar") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Materia propia") }, { menu = false; editing = Subject(color = store.all.size) })
                    DropdownMenuItem({ Text("Cargar con código") }, { menu = false; joining = true })
                }
            }
        })
    }) { pad ->
        PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; store.sync(); store.syncTecTlajo(); refreshing = false } },
                         modifier = Modifier.padding(pad).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (store.tecUser != null) {
                    item { SectionTitle("TecTlajo") }
                    items(store.myCourses, key = { "tt${it.id}" }) { c ->
                        CourseRow(c, store.tasks.count { it.courseId == c.id && !it.done }) { course = c }
                    }
                    item {
                        TextButton(onClick = { choosing = true }) { Icon(Icons.Filled.Tune, null); Text("  Elegir mis materias") }
                        TextButton(onClick = { searchingCourses = true }) { Icon(Icons.Filled.Search, null); Text("  Buscar e inscribirme a una materia") }
                        Text("Contenido, foros, trabajos y calificaciones de cada materia.",
                             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (store.classes.isNotEmpty()) {
                    item { SectionTitle("De la escuela") }
                    items(store.classes, key = { it.id }) { s ->
                        SubjectRow(s, pending(s), Modifier.card()) {
                            IconButton(onClick = { dropping = s }) {
                                Icon(Icons.Filled.RemoveCircleOutline, "Dar de baja", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (store.subjects.isNotEmpty()) {
                    item { SectionTitle("Mías") }
                    items(store.subjects, key = { it.id }) { s ->
                        SubjectRow(s, pending(s), Modifier.card { editing = s })
                    }
                }
                if (store.all.isEmpty() && store.tecUser == null) item {
                    Text("Sin materias. Toca + para cargar tu grupo o agregar una.",
                         color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 40.dp))
                }
            }
        }
    }

    editing?.let { SubjectForm(store, it) { editing = null } }
    if (joining) JoinSheet(store) { joining = false }
    dropping?.let { s ->
        AlertDialog(
            onDismissRequest = { dropping = null },
            title = { Text("¿Dar de baja ${s.name}?") },
            text = { Text("Deja de salir en tu horario. La puedes volver a cargar con el código del grupo.") },
            confirmButton = { TextButton(onClick = { dropping = null; store.launch { store.drop(s.id) } }) { Text("Dar de baja") } },
            dismissButton = { TextButton(onClick = { dropping = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
         fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SubjectForm(store: Store, original: Subject, onClose: () -> Unit) {
    var draft by remember { mutableStateOf(original) }
    var adding by remember { mutableStateOf(false) }
    val exists = store.subjects.any { it.id == original.id }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
               verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (exists) draft.name else "Nueva materia", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, label = { Text("Materia") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(draft.room, { draft = draft.copy(room = it) }, label = { Text("Salón (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(draft.bring ?: "", { draft = draft.copy(bring = it.ifBlank { null }) },
                              label = { Text("Qué llevar (opcional)") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                (0 until paletteSize).forEach { i ->
                    Box(Modifier.size(30.dp).background(subjectColor(i), CircleShape).clickable { draft = draft.copy(color = i) },
                        contentAlignment = Alignment.Center) {
                        if (Math.floorMod(draft.color, paletteSize) == i) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
            SectionTitle("Horarios")
            draft.slots.sortedWith(compareBy({ it.day }, { it.start })).forEach { slot ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${dayName(slot.day).replaceFirstChar { it.uppercase() }}  ${hm(slot.start)}–${hm(slot.end)}", Modifier.weight(1f))
                    IconButton(onClick = { draft = draft.copy(slots = draft.slots - slot) }) { Icon(Icons.Filled.Close, "Quitar") }
                }
            }
            OutlinedButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, null); Text(" Agregar horario") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (exists) {
                    OutlinedButton(onClick = { store.deleteSubject(original.id); onClose() }) {
                        Icon(Icons.Filled.Delete, null); Text(" Borrar")
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(enabled = draft.name.isNotBlank(), onClick = { store.upsert(draft.copy(name = draft.name.trim())); onClose() }) { Text("Guardar") }
            }
        }
    }

    if (adding) SlotDialog(onDismiss = { adding = false }) { days, start, end ->
        draft = draft.copy(slots = draft.slots + days.map { Slot(day = it, start = start, end = end) })
        adding = false
    }
}

/** Elige varios días y una hora: crea un bloque por día. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SlotDialog(onDismiss: () -> Unit, onAdd: (Set<Int>, Int, Int) -> Unit) {
    var days by remember { mutableStateOf(setOf<Int>()) }
    val start = rememberTimePickerState(8, 0, is24Hour = true)
    val end = rememberTimePickerState(9, 0, is24Hour = true)
    val s = start.hour * 60 + start.minute
    val e = end.hour * 60 + end.minute

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo horario") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..7).forEach { d ->
                        FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(dayShort[d]) })
                    }
                }
                Text("Inicio"); TimeInput(start)
                Text("Fin"); TimeInput(end)
            }
        },
        confirmButton = { TextButton(enabled = days.isNotEmpty() && e > s, onClick = { onAdd(days, s, e) }) { Text("Agregar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** El alumno escribe el código de su grupo y elige qué clases lleva (cubre a los irregulares). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JoinSheet(store: Store, onClose: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<RGrupo?>(null) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun search() = scope.launch {
        busy = true
        try {
            val g = store.group(code.trim().uppercase())
            found = g
            picked = g?.clases?.map { it.id }?.toSet() ?: emptySet()
            error = if (g == null) "No hay ningún grupo con ese código." else null
        } catch (e: Exception) { error = e.message }
        busy = false
    }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()),
               verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Cargar horario", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(code, { code = it }, label = { Text("Código del grupo") }, singleLine = true, modifier = Modifier.weight(1f),
                                  keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
                                  keyboardActions = KeyboardActions(onSearch = { search() }))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { search() }, enabled = code.isNotBlank() && !busy) { Text("Buscar") }
            }
            Text(error ?: "Te lo da tu coordinación. Si llevas materias de otro grupo, después cargas también ese código y eliges solo esas.",
                 style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            found?.let { g ->
                SectionTitle("${g.nombre}: ¿cuáles llevas?")
                g.clases.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c.id in picked, { picked = if (it) picked + c.id else picked - c.id })
                        SubjectRow(c.subject())
                    }
                }
                Button(enabled = picked.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    scope.launch {
                        busy = true
                        try { store.enroll(picked); onClose() } catch (e: Exception) { error = e.message }
                        busy = false
                    }
                }) { Text("Agregar ${picked.size} clase${if (picked.size == 1) "" else "s"}") }
            }
        }
    }
}

// MARK: - Tareas

private enum class Bucket(val title: String) { Overdue("Atrasadas"), Today("Hoy"), Tomorrow("Mañana"), Week("Esta semana"), Later("Más adelante"), Done("Hechas") }

private fun bucket(t: TaskItem): Bucket {
    val due = Instant.ofEpochMilli(t.due).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when {
        t.done -> Bucket.Done
        t.due < System.currentTimeMillis() -> Bucket.Overdue
        due == today -> Bucket.Today
        due == today.plusDays(1) -> Bucket.Tomorrow
        due < today.plusDays(7) -> Bucket.Week
        else -> Bucket.Later
    }
}

// Los formatos de fecha se crean una sola vez (antes, uno por renglón en cada redibujo de la lista).
private val fmtDue: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, H:mm", es)
private val fmtHour: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
private val fmtWeekday: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE", es)
private val fmtDayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", es)

fun dueText(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmtDue)

/** Los tres grupos grandes del resumen de arriba: lo atrasado, lo de estos días y lo que viene después. */
private enum class Scope(val title: String) { Overdue("Atrasadas"), Current("Esta semana"), Future("Más adelante") }

private val Bucket.scope: Scope?
    get() = when (this) {
        Bucket.Overdue -> Scope.Overdue
        Bucket.Today, Bucket.Tomorrow, Bucket.Week -> Scope.Current
        Bucket.Later -> Scope.Future
        Bucket.Done -> null
    }

@Composable
private fun scopeColor(s: Scope) = when (s) { Scope.Overdue -> T.c.danger; Scope.Current -> T.c.warn; Scope.Future -> T.c.primary }

private fun scopeIcon(s: Scope) = when (s) { Scope.Overdue -> Icons.Filled.Error; Scope.Current -> Icons.Filled.Schedule; Scope.Future -> Icons.Filled.CalendarMonth }

/** Resumen de pendientes: cuántas hay atrasadas, de esta semana y de más adelante. Tocar uno deja solo ese grupo. */
@Composable
private fun TaskSummary(counts: Map<Scope, Int>, selected: Scope?, onSelect: (Scope?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Scope.entries.forEach { sc ->
            val n = counts[sc] ?: 0
            val on = selected == sc
            val color = scopeColor(sc)
            val bg by androidx.compose.animation.animateColorAsState(if (on) color.copy(alpha = 0.16f) else T.c.card, label = "resumen")
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier.weight(1f).background(bg, shape)
                    .then(if (on) Modifier.border(1.5.dp, color, shape) else Modifier)
                    .clip(shape)
                    .selectable(on, enabled = n > 0 || on, role = Role.Tab) { onSelect(if (on) null else sc) }
                    .semantics { contentDescription = "${sc.title}: $n" }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(scopeIcon(sc), null, Modifier.size(18.dp), tint = if (n == 0) T.c.inkSoft else color)
                    AnimatedContent(n, label = "cuenta") {
                        Text("$it", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (it == 0) T.c.inkSoft else T.c.ink)
                    }
                }
                Text(sc.title, style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Encabezado de cada grupo de la lista: ícono (solo lo urgente), nombre y cuántas tareas tiene. */
@Composable
private fun BucketHeader(b: Bucket, count: Int) {
    val color = when (b) { Bucket.Overdue -> T.c.danger; Bucket.Today -> T.c.warn; else -> T.c.inkSoft }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp)) {
        if (b == Bucket.Overdue) Icon(Icons.Filled.Error, null, Modifier.size(16.dp), tint = color)
        if (b == Bucket.Today) Icon(Icons.Filled.Schedule, null, Modifier.size(16.dp), tint = color)
        Text(b.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = color)
        Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color,
             modifier = Modifier.background(color.copy(alpha = 0.14f), CircleShape).padding(horizontal = 8.dp, vertical = 1.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(store: Store) {
    var editing by remember { mutableStateOf<TaskItem?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<TaskItem?>(null) }
    var showDone by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val groups = store.tasks.sortedBy { it.due }.groupBy(::bucket)
    // Resumen de arriba; si el grupo elegido se queda vacío (ya no hay atrasadas), se vuelve a ver todo.
    var picked by remember { mutableStateOf<Scope?>(null) }
    val counts = Scope.entries.associateWith { sc -> groups.entries.sumOf { (b, l) -> if (b.scope == sc) l.size else 0 } }
    val active = picked?.takeIf { (counts[it] ?: 0) > 0 }

    // Las de TecTlajo se abren dentro de la app: indicaciones, archivos y entrega.
    opened?.let { t -> AssignmentScreen(store, t) { opened = null }; return }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Tareas", fontWeight = FontWeight.Bold) }, actions = {
                if (store.tecUser != null) Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.School, "TecTlajo") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("TecTlajo · ${store.tecUser}") }, {}, enabled = false)
                        DropdownMenuItem({ Text("Actualizar tareas") }, { menu = false; store.launch { store.syncTecTlajo() } })
                        DropdownMenuItem({ Text("Desconectar TecTlajo") }, { menu = false; store.disconnectTecTlajo() })
                    }
                }
            })
        },
        floatingActionButton = { FloatingActionButton(onClick = { editing = TaskItem() }) { Icon(Icons.Filled.Add, "Agregar") } },
    ) { pad ->
      PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; store.syncTecTlajo(); refreshing = false } },
                       modifier = Modifier.padding(pad).fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (store.tecUser == null) item(key = "tectlajo") {
                Row(Modifier.fillMaxWidth().card { connecting = true }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.School, null, tint = T.c.primary)
                    Column(Modifier.weight(1f)) {
                        Text("Conecta TecTlajo", fontWeight = FontWeight.Bold)
                        Text("Ve aquí las tareas de la plataforma y recibe un aviso cuando suban una nueva.",
                             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else store.tecError?.let { e -> item(key = "tectlajo-error") {
                Detail(Icons.Filled.Warning, e)
            } }
            if (counts.values.sum() > 0) item(key = "resumen") { TaskSummary(counts, active) { picked = it } }
            Bucket.entries.forEach { b ->
                val list = groups[b] ?: return@forEach
                if (active != null && b.scope != active) return@forEach
                item(key = b.name) {
                    if (b == Bucket.Done) {
                        // Las hechas van plegadas: con TecTlajo se juntan muchas entregadas.
                        Row(Modifier.fillMaxWidth().clickable { showDone = !showDone }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("${b.title} (${list.size})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            Icon(if (showDone) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                 if (showDone) "Ocultar hechas" else "Mostrar hechas", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        BucketHeader(b, list.size)
                    }
                }
                items(if (b == Bucket.Done && !showDone) emptyList() else list, key = { it.id }) { t ->
                    val open: (() -> Unit)? = when {
                        t.assignId != null -> ({ opened = t })
                        t.link != null -> ({ uri.openUri(t.link) })
                        t.school -> null
                        else -> ({ editing = t })
                    }
                    TaskRow(t, store.subject(t.subjectId), Modifier.animateItem().card(open)) { store.toggleDone(t) }
                }
            }
            if (store.tasks.isEmpty()) item {
                Text("Sin tareas. Toca + para agregar una.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 40.dp))
            }
        }
      }
    }
    editing?.let { TaskForm(store, it) { editing = null } }
    if (connecting) TecTlajoConnect(store) { connecting = false }
}

/** Conectar TecTlajo: usuario y contraseña de la plataforma; la contraseña no se guarda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TecTlajoConnect(store: Store, onClose: () -> Unit) {
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Conectar TecTlajo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(user, { user = it }, label = { Text("Usuario") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                              keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Next))
            OutlinedTextField(password, { password = it }, label = { Text("Contraseña") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                              visualTransformation = PasswordVisualTransformation(),
                              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
            Text("Son los mismos datos con los que entras a TecTlajo. La contraseña solo se usa para conectar y no se guarda; tus tareas se quedan en tu teléfono.",
                 style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text(it, color = T.c.danger) }
            Button(enabled = !busy && user.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true; error = null
                scope.launch {
                    try { store.connectTecTlajo(user.trim(), password); onClose() } catch (e: Exception) { error = e.message ?: "No se pudo conectar" }
                    busy = false
                }
            }) { Text(if (busy) "Conectando…" else "Conectar") }
        }
    }
}

@Composable
fun TaskRow(t: TaskItem, subject: Subject?, modifier: Modifier = Modifier, toggle: () -> Unit) {
    // Las de TecTlajo no tienen materia propia: el color sale del curso para que cada curso se distinga.
    val color = subject?.let { subjectColor(it.color) } ?: t.courseId?.let { subjectColor(it) } ?: T.c.inkSoft
    val fromPlatform = t.assignId != null
    val now = System.currentTimeMillis()
    val late = !t.done && t.due < now
    val soon = !t.done && !late && t.due < now + 2 * 86_400_000
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        // Las de TecTlajo se marcan solas al entregarlas en la plataforma.
        IconButton(onClick = toggle, enabled = !fromPlatform, modifier = Modifier.size(36.dp)) {
            AnimatedContent(t.done, label = "hecha") { done ->
                Icon(if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, if (done) "Hecha" else "Pendiente",
                     tint = if (done) T.c.primary else color, modifier = Modifier.size(26.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t.title, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                 textDecoration = if (t.done && !fromPlatform) TextDecoration.LineThrough else null,
                 color = if (t.done) T.c.inkSoft else T.c.ink)
            (subject?.name ?: t.course)?.let { name ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).background(color, CircleShape))
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = T.c.inkSoft, maxLines = 1,
                         overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (fromPlatform) Icon(Icons.Filled.School, "De TecTlajo", Modifier.size(14.dp), tint = T.c.inkSoft)
                    if (t.school) Icon(Icons.Filled.Person, "La dejó el maestro", Modifier.size(14.dp), tint = T.c.inkSoft)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val (fg, bg) = when {
                    late -> T.c.danger to T.c.danger.copy(alpha = 0.14f)
                    soon -> onPencil to T.c.pencil.copy(alpha = 0.55f)
                    else -> T.c.inkSoft to T.c.raised
                }
                Row(Modifier.background(bg, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (late) Icons.Filled.Error else Icons.Filled.Schedule, null, Modifier.size(13.dp), tint = fg)
                    Text(" " + taskStatusText(t.due, t.done), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg)
                }
                if (fromPlatform && t.done) {
                    Text("✓ Entregada", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = T.c.primary,
                         modifier = Modifier.background(T.c.primary.copy(alpha = 0.12f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
        if (fromPlatform) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(top = 8.dp), tint = T.c.inkSoft)
    }
}

/** "Hoy 23:59", "Mañana 8:00", "viernes 23:59" o "12 nov 23:59". */
fun taskDueText(ms: Long): String {
    val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = LocalDate.now(d.zone)
    val hour = fmtHour.format(d)
    return when (d.toLocalDate()) {
        today -> "Hoy $hour"
        today.plusDays(1) -> "Mañana $hour"
        else -> if (kotlin.math.abs(ms - System.currentTimeMillis()) < 6 * 86_400_000L)
                    d.format(fmtWeekday) + " $hour"
                else d.format(fmtDayMonth).replace(".", "") + " $hour"
    }
}

/**
 * Para la lista: las atrasadas dicen hace cuánto vencieron ("Venció hace 2 días") y las que están por vencer,
 * cuánto falta ("Hoy 23:59 · faltan 5 h"). Las demás, su fecha de siempre.
 */
fun taskStatusText(ms: Long, done: Boolean, now: Long = System.currentTimeMillis()): String {
    if (done) return taskDueText(ms)
    val diff = ms - now
    val min = kotlin.math.abs(diff) / 60_000
    return when {
        diff < 0 && min < 60 -> "Venció hace ${maxOf(min, 1L)} min"
        diff < 0 && min < 24 * 60 -> "Venció hace ${min / 60} h"
        diff < 0 && min < 7 * 24 * 60 -> (min / 1440).let { "Venció hace $it día${if (it == 1L) "" else "s"}" }
        diff < 0 -> "Venció el " + Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmtDayMonth).replace(".", "")
        min < 60 -> taskDueText(ms) + " · faltan ${maxOf(min, 1L)} min"
        min < 12 * 60 -> taskDueText(ms) + " · faltan ${min / 60} h"
        else -> taskDueText(ms)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskForm(store: Store, original: TaskItem, onClose: () -> Unit) {
    var draft by remember { mutableStateOf(original) }
    var pickSubject by remember { mutableStateOf(false) }
    val exists = store.tasks.any { it.id == original.id }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Tarea", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(draft.title, { draft = draft.copy(title = it) }, label = { Text("Tarea o aviso") }, modifier = Modifier.fillMaxWidth())
            Box {
                OutlinedButton(onClick = { pickSubject = true }) { Text("Materia: ${store.subject(draft.subjectId)?.name ?: "Ninguna"}") }
                DropdownMenu(pickSubject, { pickSubject = false }) {
                    DropdownMenuItem({ Text("Ninguna") }, { draft = draft.copy(subjectId = null); pickSubject = false })
                    store.all.forEach { s -> DropdownMenuItem({ Text(s.name) }, { draft = draft.copy(subjectId = s.id); pickSubject = false }) }
                }
            }
            DateTimeField(draft.due) { draft = draft.copy(due = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (exists) OutlinedButton(onClick = { store.deleteTask(original.id); onClose() }) { Icon(Icons.Filled.Delete, null); Text(" Borrar") }
                Spacer(Modifier.weight(1f))
                Button(enabled = draft.title.isNotBlank(), onClick = { store.upsert(draft.copy(title = draft.title.trim())); onClose() }) { Text("Guardar") }
            }
        }
    }
}

/** Botones de fecha y hora que abren los selectores de Material. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeField(millis: Long, withTime: Boolean = true, onChange: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val current = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { pickDate = true }) {
            Text(current.format(DateTimeFormatter.ofPattern("EEE d 'de' MMM", es)))
        }
        if (withTime) OutlinedButton(onClick = { pickTime = true }) { Text(hm(current.hour * 60 + current.minute)) }
    }

    if (pickDate) {
        // El DatePicker trabaja en UTC a medianoche.
        val state = rememberDatePickerState(current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val d = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        onChange(LocalDateTime.of(d, current.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                    }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancelar") } },
        ) { DatePicker(state) }
    }
    if (pickTime) {
        val state = rememberTimePickerState(current.hour, current.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            text = { TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    onChange(LocalDateTime.of(current.toLocalDate(), LocalTime.of(state.hour, state.minute)).atZone(zone).toInstant().toEpochMilli())
                    pickTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancelar") } },
        )
    }
}

