package mx.tecnm.tlajomulco.horario

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backpack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.FreeBreakfast
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.draw.scale
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

val es: Locale = Locale.forLanguageTag("es-MX")
val dayLetters = listOf("", "L", "M", "X", "J", "V", "S", "D")
val dayShort = listOf("", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
fun dayName(d: Int) = java.time.DayOfWeek.of(d).getDisplayName(TextStyle.FULL, es)
fun String.capitalized() = replaceFirstChar { it.titlecase(es) }

/** Fecha de ese día (1 = lunes) dentro de la semana actual. */
fun dateInWeek(d: Int): LocalDate = LocalDate.now().let { it.plusDays((d - it.dayOfWeek.value).toLong()) }

/** "Lun · Mié 8:00–9:00  |  Vie 10:00–12:00" */
fun scheduleSummary(slots: List<Slot>) = slots.sortedBy { it.start }.groupBy { it.start to it.end }.entries
    .joinToString("  |  ") { (k, v) -> v.sortedBy { it.day }.joinToString(" · ") { dayShort[it.day] } + " ${hm(k.first)}–${hm(k.second)}" }

fun durationText(m: Int) = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} min"
}

/** Una clase en el horario de un día. `moved` = ese día se da en otro horario (adelanto o intercambio). */
data class Entry(val subject: Subject, val slot: Slot, val moved: Boolean = false) {
    val color: Color @Composable get() = subjectColor(subject.color)
    val room get() = slot.room ?: subject.room
}

enum class ClassState { Past, Now, Future }

fun noticeIcon(tipo: String): ImageVector = when (tipo) {
    "sin_clase" -> Icons.Filled.Cancel
    "tarde" -> Icons.Filled.Schedule
    "receso" -> Icons.Filled.FreeBreakfast
    "cambio_aula" -> Icons.Filled.SwapHoriz
    else -> Icons.Filled.Campaign
}

@Composable
fun noticeColor(tipo: String) = when (tipo) {
    "sin_clase" -> T.c.danger
    "mensaje" -> T.c.primary
    else -> T.c.warn
}

/** Horario de un día a la vez, como línea de tiempo. Lo usan alumno y maestro. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(store: Store) {
    val today = LocalDate.now().dayOfWeek.value
    var day by rememberSaveable { mutableIntStateOf(today) }
    var editing by remember { mutableStateOf<Subject?>(null) }
    var joining by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf<String?>(null) }   // submenú abierto en los avisos rápidos: "tarde" o "receso"
    var quick by remember { mutableStateOf<Pair<String, Int?>?>(null) }
    var noticeFor by remember { mutableStateOf<Set<String>?>(null) }
    var changing by remember { mutableStateOf(false) }
    var groupPost by remember { mutableStateOf<Boolean?>(null) }   // formulario del jefe de grupo: false = aviso, true = votación
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val now by produceState(LocalTime.now()) { while (true) { delay(30_000); value = LocalTime.now() } }
    val nowMin = now.hour * 60 + now.minute

    // Las clases de ese día de esta semana, con los cambios de horario de ese día aplicados: la clase movida
    // sale de su fecha original y aparece en su nueva fecha con su nuevo horario y aula.
    fun entries(d: Int): List<Entry> {
        val date = dateInWeek(d).toString()
        val normal = store.all.flatMap { s -> s.slots.filter { it.day == d }.map { Entry(s, it) } }
            .filter { e -> store.changes.none { it.bloqueId == e.slot.id && it.fecha == date } }
        val moved = store.changes.filter { it.nuevaFecha == date }.mapNotNull { k ->
            val s = store.subjectOfSlot(k.bloqueId) ?: return@mapNotNull null
            val slot = s.slots.first { it.id == k.bloqueId }
            Entry(s, slot.copy(day = d, start = clock(k.inicio), end = clock(k.fin), room = k.aula?.nombre ?: slot.room), moved = true)
        }
        return (normal + moved).sortedBy { it.slot.start }
    }
    // Los 7 días se arman una sola vez y solo cuando cambian las clases, los cambios de horario o la semana
    // (antes se rearmaban unas 16 veces en cada redibujo: la lista, la tarjeta de ahora y cada día de la tira).
    val week = remember(store.classes, store.subjects, store.changes, dateInWeek(1)) { (1..7).associateWith { entries(it) } }
    val items = week.getValue(day)
    val todays = week.getValue(today)
    val currentOrNext = todays.firstOrNull { it.slot.start <= nowMin && nowMin < it.slot.end }
        ?: todays.firstOrNull { it.slot.start > nowMin }
    fun state(e: Entry) = when {
        day != today -> ClassState.Future
        e.slot.end <= nowMin -> ClassState.Past
        e.slot.start <= nowMin -> ClassState.Now
        else -> ClassState.Future
    }
    // Pantalla de cambios de clase del maestro (reemplaza al horario mientras está abierta).
    if (changing) { ClassChangesScreen(store) { changing = false }; return }

    val firstName = store.session?.profile?.nombre?.substringBefore(" ")
    val dayHeading = if (day == today) "Hoy" else "${dayName(day).capitalized()} ${dateInWeek(day).dayOfMonth}"

    Scaffold(
        containerColor = T.c.paper,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = T.c.paper),
                title = {
                    Column {
                        // Un renglón cada uno: la barra tiene alto fijo y un nombre largo empujaba la fecha bajo los días.
                        Text(if (firstName != null) "Hola, $firstName" else "Horario", fontWeight = FontWeight.Bold, color = T.c.ink,
                             maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", es)).capitalized(),
                             style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    Box {
                        if (store.isTeacher) {
                            IconButton(onClick = { menu = true; sub = null }) { Icon(Icons.Filled.Campaign, "Avisar") }
                            DropdownMenu(menu, { menu = false }, containerColor = T.c.card) {
                                // "Llego tarde" y "Receso" abren su submenú de tiempos (como en iOS) en lugar de tres renglones cada uno.
                                val times = mapOf("tarde" to listOf(10, 20, 30), "receso" to listOf(15, 20, 30))
                                val s = sub
                                if (s != null) {
                                    DropdownMenuItem({ Text(if (s == "tarde") "Llego tarde" else "Receso", fontWeight = FontWeight.Bold) }, { sub = null },
                                                     leadingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Atrás") })
                                    HorizontalDivider(color = T.c.line)
                                    times.getValue(s).forEach { m ->
                                        DropdownMenuItem({ Text(if (s == "tarde") "$m min tarde" else "$m min") }, { menu = false; quick = s to m })
                                    }
                                    return@DropdownMenu
                                }
                                DropdownMenuItem({ Text("No habrá clase") }, { menu = false; quick = "sin_clase" to null },
                                                 leadingIcon = { Icon(noticeIcon("sin_clase"), null) })
                                listOf("tarde" to "Llego tarde", "receso" to "Receso").forEach { (k, label) ->
                                    DropdownMenuItem({ Text(label) }, { sub = k },
                                                     leadingIcon = { Icon(noticeIcon(k), null) },
                                                     trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) })
                                }
                                HorizontalDivider(color = T.c.line)
                                DropdownMenuItem({ Text("Otro aviso…") }, {
                                    menu = false
                                    noticeFor = currentOrNext?.let { setOf(it.subject.id) } ?: emptySet()
                                })
                                DropdownMenuItem({ Text("Cambios de clase…") }, { menu = false; changing = true },
                                                 leadingIcon = { Icon(Icons.Filled.SwapHoriz, null) })
                            }
                        } else {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.Add, "Agregar") }
                            DropdownMenu(menu, { menu = false }, containerColor = T.c.card) {
                                DropdownMenuItem({ Text("Cargar con código") }, { menu = false; joining = true })
                                DropdownMenuItem({ Text("Materia propia") }, { menu = false; editing = Subject(color = store.all.size) })
                                if (store.leaderGroups.isNotEmpty()) {
                                    HorizontalDivider(color = T.c.line)
                                    DropdownMenuItem({ Text("Avisar a mi grupo…") }, { menu = false; groupPost = false }, leadingIcon = { Icon(Icons.Filled.Campaign, null) })
                                    DropdownMenuItem({ Text("Nueva votación…") }, { menu = false; groupPost = true }, leadingIcon = { Icon(Icons.Filled.BarChart, null) })
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; store.sync(); refreshing = false } },
                         modifier = Modifier.padding(pad).fillMaxSize()) {
          BoxWithConstraints(Modifier.fillMaxSize()) {
            // Lo que sobra de pantalla bajo los días se reparte entre las clases (con tope) o centra "Día libre".
            // Se mide el alto de lo de arriba (avisos, días, tarjeta de ahora, título) en lugar de adivinarlo.
            val density = LocalDensity.current
            val tops = remember { mutableStateMapOf<String, Int>() }
            fun Modifier.measured(k: String) = onSizeChanged { tops[k] = it.height }
            val shown = buildList {
                if (store.syncError != null) add("err")
                store.notices.forEach { add("n" + it.id) }
                store.groupPosts.forEach { add("g" + it.id) }
                add("week")
                if (day == today && items.isNotEmpty()) add("now")
                if (items.isNotEmpty()) add("head")
            }
            val used = with(density) { shown.sumOf { tops[it] ?: 0 }.toDp() } + 16.dp * shown.size + 8.dp + 24.dp
            val spare = (maxHeight - used).coerceAtLeast(0.dp)
            val rowMin = if (items.isEmpty()) 0.dp else minOf(spare / items.size, 160.dp)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                       verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (store.syncError != null) item {
                    Row(Modifier.measured("err"), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.WifiOff, null, Modifier.size(14.dp), tint = T.c.inkSoft)
                        Text("  Sin conexión: ves lo último que se guardó", style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft)
                    }
                }
                items(store.notices, key = { "n" + it.id }) { NoticeCard(it, store.subject(it.claseId), Modifier.animateItem().measured("n" + it.id)) }
                items(store.groupPosts, key = { "g" + it.id }) { GroupPostCard(store, it, Modifier.animateItem().measured("g" + it.id)) }
                item { Box(Modifier.measured("week")) { WeekStrip(day, today, { week.getValue(it).isNotEmpty() }) { day = it } } }
                if (day == today && items.isNotEmpty()) item {
                    Box(Modifier.measured("now")) {
                        NowCard(store, nowMin, items,
                                onScan = { scanQR(context, store) },
                                onNotice = if (store.isTeacher) ({ noticeFor = currentOrNext?.let { setOf(it.subject.id) } ?: emptySet() }) else null)
                    }
                }
                if (items.isNotEmpty()) item {
                    Text("$dayHeading · ${items.size} clase${if (items.size == 1) "" else "s"}",
                         style = MaterialTheme.typography.titleSmall, color = T.c.inkSoft, modifier = Modifier.measured("head"))
                }
                // Sin espacio entre filas: la línea del tiempo va de una tarjeta a la otra.
                item {
                    Column {
                        items.forEachIndexed { i, e ->
                            key(e.slot.id) {
                                TimelineRow(e, state(e), isFirst = i == 0, isLast = i == items.lastIndex, teacherView = store.isTeacher,
                                            minHeight = rowMin,
                                            cancelled = store.cancellation(e.subject.id, dateInWeek(day)) != null,
                                            onClick = if (store.isSchool(e.subject)) null else ({ editing = e.subject }))
                            }
                        }
                    }
                }
                if (items.isEmpty() && store.all.isNotEmpty()) item {
                    Column(Modifier.fillMaxWidth().heightIn(min = maxOf(spare, 200.dp)), horizontalAlignment = Alignment.CenterHorizontally,
                           verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                        Icon(Icons.Filled.WbSunny, null, tint = T.c.pencil, modifier = Modifier.size(44.dp))
                        Text("Día libre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
                        Text("No tienes clases el ${dayName(day)}.", color = T.c.inkSoft)
                    }
                }
                if (store.all.isEmpty()) item { EmptySchedule(store.isTeacher, onJoin = { joining = true }, onAdd = { editing = Subject() }) }
            }
          }
        }
    }

    editing?.let { s -> SubjectForm(store, s) { editing = null } }
    if (joining) JoinSheet(store) { joining = false }
    noticeFor?.let { NoticeForm(store, it) { noticeFor = null } }
    groupPost?.let { GroupPostSheet(store, it) { groupPost = null } }
    quick?.let { (tipo, minutes) ->
        AlertDialog(
            onDismissRequest = { quick = null },
            containerColor = T.c.card,
            icon = { Icon(noticeIcon(tipo), null, tint = noticeColor(tipo)) },
            title = { Text(Notice("", "", tipo, "", minutes).text, textAlign = TextAlign.Center) },
            text = {
                Text(currentOrNext?.let { "Se avisará a ${it.subject.name}" + (it.subject.group?.let { g -> " · $g" } ?: "") + "." }
                     ?: "Ya no tienes clases hoy. Usa «Otro aviso…» para elegir día y grupo.")
            },
            confirmButton = {
                currentOrNext?.let { e ->
                    Button(onClick = {
                        quick = null
                        store.launch {
                            store.sendNotice(tipo, listOf(e.subject.id), LocalDate.now(SCHOOL_TZ), minutes, null, "")
                            store.alert = "Aviso enviado"
                        }
                    }) { Text("Enviar aviso") }
                }
            },
            dismissButton = { TextButton(onClick = { quick = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun EmptySchedule(teacher: Boolean, onJoin: () -> Unit, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
           verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(72.dp).background(T.c.primary.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Schedule, null, tint = T.c.primary, modifier = Modifier.size(36.dp))
        }
        if (teacher) {
            Text("Sin clases asignadas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
            Text("Cuando el administrador te asigne grupos, aparecerán aquí.", textAlign = TextAlign.Center, color = T.c.inkSoft)
        } else {
            Text("Arma tu horario", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
            Text("Carga las clases de tu grupo con el código que te da la escuela, o agrega tus propias materias.",
                 textAlign = TextAlign.Center, color = T.c.inkSoft)
            Button(onClick = onJoin, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cargar con código") }
            TextButton(onClick = onAdd) { Text("Agregar materia propia") }
        }
    }
}

@Composable
fun NoticeCard(n: Notice, subject: Subject?, modifier: Modifier = Modifier) {
    val color = noticeColor(n.tipo)
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.fillMaxWidth().background(T.c.card, shape).border(1.dp, color.copy(alpha = 0.3f), shape).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(color.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(noticeIcon(n.tipo), null, tint = color, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(subject?.let { it.name + (it.group?.let { g -> " · $g" } ?: "") } ?: "Aviso",
                 style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft)
            Text(n.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = T.c.ink)
            if (n.fecha != today()) {
                Text(LocalDate.parse(n.fecha).format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", es)).capitalized(),
                     style = MaterialTheme.typography.labelSmall, color = T.c.inkSoft)
            }
        }
    }
}

/** Lunes a domingo de esta semana con su fecha. */
@Composable
fun WeekStrip(selected: Int, today: Int, hasClasses: (Int) -> Boolean, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..7).forEach { d ->
            val on = d == selected
            val bg by animateColorAsState(if (on) T.c.primary else T.c.card, tween(250), label = "dia")
            val number = dateInWeek(d).dayOfMonth
            val shape = RoundedCornerShape(14.dp)
            Column(
                Modifier.weight(1f).heightIn(min = 64.dp)
                    .background(bg, shape)
                    .then(if (d == today && !on) Modifier.border(1.5.dp, T.c.primary.copy(alpha = 0.45f), shape) else Modifier)
                    .selectable(on, role = Role.Tab) { onSelect(d) }
                    .semantics { contentDescription = "${dayName(d)} $number" + (if (d == today) ", hoy" else "") + (if (hasClasses(d)) ", con clases" else "") }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(dayLetters[d], style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                     color = if (on) T.c.onPrimary.copy(alpha = 0.85f) else T.c.inkSoft)
                Text("$number", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                     color = if (on) T.c.onPrimary else if (d == today) T.c.primary else T.c.ink)
                Spacer(Modifier.height(3.dp))
                Box(Modifier.size(5.dp).background(if (!hasClasses(d)) Color.Transparent else if (on) T.c.onPrimary else T.c.primary, CircleShape))
            }
        }
    }
}

/** Tarjeta principal del día: la clase de ahora con su avance, o la siguiente. */
@Composable
fun NowCard(store: Store, nowMin: Int, entries: List<Entry>, onScan: (() -> Unit)?, onNotice: (() -> Unit)?) {
    var showList by remember { mutableStateOf(false) }
    val current = entries.firstOrNull { it.slot.start <= nowMin && nowMin < it.slot.end }
    val next = entries.firstOrNull { it.slot.start > nowMin }
    val e = current ?: next
    val shape = RoundedCornerShape(24.dp)

    if (e == null) {
        val pending = store.tasks.count { !it.done }
        Row(Modifier.fillMaxWidth().background(T.c.card, shape).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.TaskAlt, null, tint = T.c.primary, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Terminaste por hoy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = T.c.ink)
                Text(if (pending == 0) "No tienes tareas pendientes" else "Te quedan $pending tarea${if (pending == 1) "" else "s"} pendiente${if (pending == 1) "" else "s"}",
                     color = T.c.inkSoft)
            }
        }
        return
    }

    val todayDate = LocalDate.now()
    store.cancellation(e.subject.id, todayDate)?.let { cancelled ->
        // Tiempo libre: desde ahora (o desde que empezaba) hasta la siguiente clase que sí hay.
        val from = maxOf(nowMin, e.slot.start)
        val nextReal = entries.firstOrNull { it.slot.start >= e.slot.end && store.cancellation(it.subject.id, todayDate) == null }
        CancelledCard(e, cancelled, from, nextReal?.slot?.start)
        return
    }

    val arrived = store.arrivals[e.slot.id]
    val color = e.color
    Column(
        Modifier.fillMaxWidth()
            .background(T.c.card, shape)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.18f), color.copy(alpha = 0.02f))), shape)
            .border(1.dp, color.copy(alpha = 0.25f), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (current != null) "AHORA" else "SIGUIENTE",
                 style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                 color = if (current != null) onPencil else T.c.inkSoft,
                 modifier = Modifier.background(if (current != null) T.c.pencil else T.c.raised, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp))
            Spacer(Modifier.weight(1f))
            if (current != null) Text("${percent(current, nowMin)}%", style = MaterialTheme.typography.headlineSmall,
                                      fontWeight = FontWeight.Bold, fontFamily = FontFamily.Default, color = T.c.ink)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.subject.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = T.c.ink)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (e.room.isNotEmpty()) Detail(Icons.Filled.Place, e.room, MaterialTheme.typography.bodyMedium)
                if (store.isTeacher) e.subject.group?.let { Detail(Icons.Filled.Groups, it, MaterialTheme.typography.bodyMedium) }
            }
        }
        if (current != null) {
            val progress by animateFloatAsState(percent(current, nowMin) / 100f, tween(600), label = "avance")
            Box(Modifier.fillMaxWidth().height(8.dp).background(T.c.line, CircleShape)
                    .semantics { contentDescription = "Avance de la clase: ${percent(current, nowMin)} por ciento" }) {
                Box(Modifier.fillMaxWidth(progress.coerceAtLeast(0.03f)).fillMaxHeight().background(color, CircleShape))
            }
            Text("Faltan ${durationText(current.slot.end - nowMin)}", style = MaterialTheme.typography.labelLarge, color = T.c.inkSoft)
        } else {
            Text("Empieza a las ${hm(e.slot.start)} · en ${durationText(e.slot.start - nowMin)}",
                 style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = T.c.inkSoft)
        }
        AnimatedVisibility(arrived != null, enter = scaleIn(initialScale = 0.8f) + fadeIn()) {
            val at = arrived?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime() }
            val hora = at?.let { hm(it.hour * 60 + it.minute) } ?: ""
            Row(Modifier.background(T.c.primary.copy(alpha = 0.12f), CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = T.c.primary, modifier = Modifier.size(18.dp))
                Text(if (store.isTeacher) "  Entrada registrada · $hora" else "  El maestro ya llegó · $hora",
                     style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = T.c.primary)
            }
        }
        // Alumno: en cuanto el maestro registra su llegada, puede marcar su asistencia con el mismo QR del aula.
        if (!store.isTeacher && arrived != null && onScan != null) {
            val mine = store.myMarks[e.slot.id]
            AnimatedVisibility(mine == null, enter = scaleIn(initialScale = 0.9f) + fadeIn()) {
                Button(onClick = onScan, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.QrCodeScanner, null, Modifier.size(18.dp)); Text("  Marcar mi asistencia", fontWeight = FontWeight.SemiBold)
                }
            }
            AnimatedVisibility(mine != null, enter = scaleIn(initialScale = 0.8f) + fadeIn()) {
                val at = mine?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime() }
                MarkedChip("Tu asistencia · " + (at?.let { hm(it.hour * 60 + it.minute) } ?: ""))
            }
        }
        if (store.isTeacher && onScan != null && onNotice != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 2.dp)) {
                // Ya registró su entrada: el botón desaparece y en su lugar queda la lista de asistencia.
                if (arrived == null) {
                    Button(onClick = onScan, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.QrCodeScanner, null, Modifier.size(18.dp)); Text("  Registrar entrada", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(onClick = { showList = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.Groups, null, Modifier.size(18.dp)); Text("  Lista", fontWeight = FontWeight.SemiBold)
                    }
                }
                OutlinedButton(onClick = onNotice, shape = RoundedCornerShape(14.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Campaign, null, Modifier.size(18.dp)); Text("  Avisar")
                }
            }
        }
        if (showList) AttendanceSheet(store, e) { showList = false }
    }
}

/** La clase de ahora (o la siguiente) se canceló: se dice claro y se muestra el tiempo libre. */
@Composable
fun CancelledCard(e: Entry, notice: Notice, from: Int, until: Int?) {
    val shape = RoundedCornerShape(24.dp)
    val free = (until ?: from) - from
    // El ícono "respira" un par de veces al aparecer.
    val bounce = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) { bounce.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 300f)) }
    Column(
        Modifier.fillMaxWidth().background(T.c.card, shape).border(1.dp, T.c.danger.copy(alpha = 0.3f), shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("CLASE CANCELADA", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = T.c.danger,
             modifier = Modifier.background(T.c.danger.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.subject.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = T.c.ink,
                 textDecoration = TextDecoration.LineThrough)
            Text(notice.texto ?: "Tu maestro avisó que hoy no habrá clase.", color = T.c.inkSoft)
        }
        Row(Modifier.fillMaxWidth().background(T.c.raised.copy(alpha = 0.7f), RoundedCornerShape(16.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(T.c.pencil.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (until == null) Icons.Filled.WbSunny else Icons.Filled.FreeBreakfast, null, tint = T.c.pencil,
                     modifier = Modifier.size(28.dp).scale(bounce.value))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                if (until != null) {
                    Text("Tienes ${durationText(free)} libre${if (free == 60) "" else "s"}",
                         style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = T.c.ink)
                    Text("De ${hm(from)} a ${hm(until)}", color = T.c.inkSoft)
                } else {
                    Text("Tienes el resto del día libre", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = T.c.ink)
                    Text("Ya no hay más clases hoy", color = T.c.inkSoft)
                }
            }
        }
    }
}

private fun percent(c: Entry, nowMin: Int): Int {
    val total = maxOf(c.slot.end - c.slot.start, 1)
    return ((nowMin - c.slot.start) * 100 / total).coerceIn(0, 100)
}

/** Una clase en la línea de tiempo: hora, punto en el riel y tarjeta. */
@Composable
fun TimelineRow(e: Entry, state: ClassState, isLast: Boolean, teacherView: Boolean, modifier: Modifier = Modifier,
                isFirst: Boolean = false, minHeight: Dp = 0.dp, cancelled: Boolean = false, onClick: (() -> Unit)?) {
    val color = e.color
    // La fila puede crecer (minHeight) para llenar la pantalla en días con pocas clases: hora, punto y contenido
    // van centrados en la tarjeta y la línea del tiempo cruza la fila completa.
    Row(modifier.fillMaxWidth().heightIn(min = minHeight).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        val alpha = if (state == ClassState.Past || cancelled) 0.55f else 1f
        // 52 de ancho y un solo renglón: "11:00" en negritas no cabía en 46 y se partía.
        Column(Modifier.width(52.dp).padding(bottom = 10.dp), horizontalAlignment = Alignment.End) {
            Text(hm(e.slot.start), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = T.c.ink.copy(alpha = alpha),
                 maxLines = 1, softWrap = false)
            Text(hm(e.slot.end), style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft.copy(alpha = alpha), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.width(22.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(2.dp).weight(1f).background(if (isFirst) Color.Transparent else T.c.line))
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (cancelled) Icon(Icons.Filled.Cancel, null, tint = T.c.danger, modifier = Modifier.size(16.dp))
                else when (state) {
                    ClassState.Now -> {
                        Box(Modifier.size(22.dp).background(T.c.pencil.copy(alpha = 0.3f), CircleShape))
                        Box(Modifier.size(12.dp).background(T.c.pencil, CircleShape))
                    }
                    ClassState.Past -> Box(Modifier.size(9.dp).background(T.c.inkSoft.copy(alpha = alpha), CircleShape))
                    ClassState.Future -> Box(Modifier.size(12.dp).border(2.5.dp, color, CircleShape))
                }
            }
            Box(Modifier.width(2.dp).weight(1f).background(if (isLast) Color.Transparent else T.c.line))
            // El hueco de 10 entre tarjetas: así el punto queda a la altura del centro de la tarjeta.
            Box(Modifier.width(2.dp).height(10.dp).background(if (isLast) Color.Transparent else T.c.line))
        }
        Spacer(Modifier.width(10.dp))
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier.weight(1f).fillMaxHeight().padding(bottom = 10.dp)
                .background(T.c.card.copy(alpha = if (state == ClassState.Past) 0.6f else 1f), shape)
                .then(if (state == ClassState.Now) Modifier.border(2.dp, color, shape) else Modifier)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(color.copy(alpha = alpha), CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.subject.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = T.c.ink.copy(alpha = alpha),
                     textDecoration = if (cancelled) TextDecoration.LineThrough else null)
                if (cancelled) Detail(Icons.Filled.Cancel, "Cancelada")
                else if (e.moved) Detail(Icons.Filled.SwapHoriz, "Cambio de horario solo este día")
                if (e.room.isNotEmpty()) Detail(Icons.Filled.Place, e.room, alpha = alpha)
                // El maestro ve a qué grupo va; el alumno ve quién le da la clase.
                if (teacherView) e.subject.group?.let { Detail(Icons.Filled.Groups, it, alpha = alpha) }
                else e.subject.teacher?.let { Detail(Icons.Filled.Person, it, alpha = alpha) }
                e.subject.bring?.let { Detail(Icons.Filled.Backpack, it, alpha = alpha) }
            }
        }
    }
}

/** Tarjeta de lista: fondo de tarjeta, esquinas redondeadas y toque opcional. */
@Composable
fun Modifier.card(onClick: (() -> Unit)? = null): Modifier =
    clip(RoundedCornerShape(16.dp)).background(T.c.card)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp, vertical = 12.dp)

@Composable
fun Detail(icon: ImageVector, text: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodySmall, alpha: Float = 1f) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = T.c.inkSoft.copy(alpha = alpha))
        Text(" $text", style = style, color = T.c.inkSoft.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

