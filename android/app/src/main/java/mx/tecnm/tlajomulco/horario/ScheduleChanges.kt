package mx.tecnm.tlajomulco.horario

import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// Cambios de horario de un solo día entre maestros (supabase/09_cambios_clase.sql):
// adelantar una clase a un horario que quedó libre, o intercambiar dos clases con otro maestro. Igual que en iOS.

/** Una clase (bloque) que un día se da en otro horario. */
@Serializable
data class ClassChange(
    val id: String,
    @SerialName("bloque_id") val bloqueId: String,
    val fecha: String,
    @SerialName("nueva_fecha") val nuevaFecha: String,
    val inicio: String,
    val fin: String,
    val motivo: String = "",
    val aula: Name? = null,
)

/** Un horario que quedó libre porque cancelaron esa clase. */
@Serializable
private data class FreeSlot(
    @SerialName("bloque_id") val bloqueId: String, @SerialName("clase_id") val claseId: String,
    val fecha: String, val materia: String, val grupo: String, val inicio: String, val fin: String, val aula: String? = null,
)

/** Un bloque del grupo, como lo regresa bloques_del_grupo(). */
@Serializable
private data class GroupBlock(
    @SerialName("bloque_id") val bloqueId: String, @SerialName("clase_id") val claseId: String, val materia: String,
    @SerialName("maestro_id") val maestroId: String? = null, val maestro: String? = null,
    val dia: Int, val inicio: String, val fin: String, val aula: String? = null,   // dia 1 = lunes
)

/** Una vez concreta de una clase: un bloque en una fecha. */
private data class ClassSession(val bloque: String, val materia: String, val maestro: String?, val fecha: String,
                                val inicio: String, val fin: String, val aula: String?) {
    val text get() = "$materia · ${dayText(fecha)}, ${hm(inicio)}–${hm(fin)}"
}

@Serializable
private data class ChangeRequest(
    val id: String,
    @SerialName("para_maestro") val paraMaestro: String,
    val estado: String,
    val mensaje: String? = null,
    @SerialName("fecha_de") val fechaDe: String,
    @SerialName("fecha_para") val fechaPara: String,
    val de: Name? = null,
    val para: Name? = null,
    @SerialName("bloque_de") val bloqueDe: Ref? = null,
    @SerialName("bloque_para") val bloquePara: Ref? = null,
) {
    @Serializable data class Ref(val inicio: String, val fin: String, val clase: C? = null)
    @Serializable data class C(val materia: Name? = null)
}

/** "08:00:00" → "8:00". */
private fun hm(s: String) = s.split(":").let { p -> if (p.size >= 2) "${p[0].toInt()}:${p[1]}" else s }

/** "2026-11-17" → "martes 17 nov". */
private fun dayText(s: String) = runCatching { LocalDate.parse(s).format(DateTimeFormatter.ofPattern("EEEE d MMM", es)) }.getOrDefault(s)

/** Las fechas de los próximos `days` días (desde `from`) en que toca un bloque de ese día (1 = lunes). */
private fun occurrences(day: Int, from: LocalDate, days: Long = 14) =
    (0..days).map { from.plusDays(it) }.filter { it.dayOfWeek.value == day }.map { it.toString() }

private fun sessions(blocks: List<GroupBlock>, from: LocalDate) = blocks.flatMap { b ->
    occurrences(b.dia, from).map { ClassSession(b.bloqueId, b.materia, b.maestro, it, b.inicio, b.fin, b.aula) }
}.sortedWith(compareBy({ it.fecha }, { it.inicio }))

private suspend inline fun <reified T> Store.rpc(name: String, body: JsonElement = buildJsonObject {}): T =
    json.decodeFromString(rpcText(name, body))


// MARK: Pantalla del maestro
// Tres pasos, igual que en iOS: grupo → materia tuya → día y a dónde se mueve (un horario libre o la clase de otro maestro).

private val shortDays = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")

/** "Lun 8:00 · Mié 10:00". */
private fun scheduleText(blocks: List<GroupBlock>) =
    blocks.sortedWith(compareBy({ it.dia }, { it.inicio })).joinToString(" · ") { "${shortDays[(it.dia - 1).coerceIn(0, 6)]} ${hm(it.inicio)}" }

/** "2026-11-17" → "Martes 17". */
private fun dayNumber(s: String) = runCatching {
    LocalDate.parse(s).format(DateTimeFormatter.ofPattern("EEEE d", es)).replaceFirstChar { it.uppercase() }
}.getOrDefault(s)

/** A dónde se mueve la clase: un horario libre (al instante) o la clase de otro maestro (se le pide). */
private data class Target(val free: FreeSlot? = null, val swap: ClassSession? = null) {
    val fecha get() = free?.fecha ?: swap!!.fecha
    val inicio get() = free?.inicio ?: swap!!.inicio
    val fin get() = free?.fin ?: swap!!.fin
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassChangesScreen(store: Store, onBack: () -> Unit) {
    var free by remember { mutableStateOf(listOf<FreeSlot>()) }
    var requests by remember { mutableStateOf(listOf<ChangeRequest>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    // Paso en el que va: sin grupo → la lista de grupos; con grupo → sus materias; con materia → mover.
    var group by remember { mutableStateOf<Pair<String, String>?>(null) }      // nombre, id de una de sus clases
    var blocks by remember { mutableStateOf<List<GroupBlock>?>(null) }
    var subject by remember { mutableStateOf<List<GroupBlock>?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        try {
            free = store.rpc("huecos_libres")
            requests = json.decodeFromString(store.getText(
                "rest/v1/solicitudes_cambio?select=id,para_maestro,estado,mensaje,fecha_de,fecha_para,de:perfiles!de_maestro(nombre),para:perfiles!para_maestro(nombre)," +
                "bloque_de:bloques!bloque_de(inicio,fin,clase:clases(materia:materias(nombre)))," +
                "bloque_para:bloques!bloque_para(inicio,fin,clase:clases(materia:materias(nombre)))&order=creado.desc&limit=30"))
            error = null
        } catch (e: Exception) { error = e.message ?: "No se pudo cargar" }
    }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(group) {
        val g = group ?: return@LaunchedEffect
        blocks = null
        blocks = try {
            store.rpc<List<GroupBlock>>("bloques_del_grupo", buildJsonObject { put("p_clase", g.second) })
        } catch (e: Exception) { error = e.message; emptyList() }
    }
    val back = { if (subject != null) subject = null else if (group != null) group = null else onBack() }
    BackHandler(onBack = back)

    fun answer(r: ChangeRequest, yes: Boolean) {
        busy = true
        scope.launch {
            try {
                store.rpcText("responder_intercambio", buildJsonObject { put("p_id", r.id); put("p_acepta", yes) })
                load(); store.sync()
            } catch (e: Exception) { error = e.message }
            busy = false
        }
    }

    val title = subject?.first()?.materia ?: group?.first ?: "Cambios de clase"
    Scaffold(topBar = {
        TopAppBar(title = { Text(title, fontWeight = FontWeight.Bold, maxLines = 1) },
                  navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad ->
        PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
                         modifier = Modifier.padding(pad).fillMaxSize()) {
            val g = group
            val s = subject
            val libres = free.filter { it.grupo == g?.first }
            when {
                g == null -> GroupsList(store, free, requests, error, busy, ::answer) { group = it }
                s == null -> GroupSubjects(store, libres, blocks, error) { subject = it }
                else -> MoveClass(store, s, blocks.orEmpty(), libres) {
                    subject = null
                    scope.launch { load(); store.sync() }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)

@Composable
private fun Pill(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = T.c.primary,
                                      modifier = Modifier.background(T.c.primary.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp))

/** Paso 1: solicitudes que me llegaron, mis grupos y el historial. */
@Composable
private fun GroupsList(store: Store, free: List<FreeSlot>, requests: List<ChangeRequest>, error: String?, busy: Boolean,
                       answer: (ChangeRequest, Boolean) -> Unit, onGroup: (Pair<String, String>) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { item { Detail(Icons.Filled.Warning, it) } }

        val incoming = requests.filter { it.estado == "pendiente" && it.paraMaestro == store.userId }
        if (incoming.isNotEmpty()) {
            item { SectionTitle("Te piden un cambio") }
            items(incoming, key = { "in" + it.id }) { r ->
                Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${r.de?.nombre ?: "Un maestro"} quiere intercambiar", fontWeight = FontWeight.Bold)
                    val soft = MaterialTheme.typography.bodyMedium
                    Text("→ Su clase: ${r.bloqueDe?.clase?.materia?.nombre.orEmpty()} · ${dayNumber(r.fechaDe)}, ${hm(r.bloqueDe?.inicio.orEmpty())}", style = soft, color = T.c.inkSoft)
                    Text("← Tu clase: ${r.bloquePara?.clase?.materia?.nombre.orEmpty()} · ${dayNumber(r.fechaPara)}, ${hm(r.bloquePara?.inicio.orEmpty())}", style = soft, color = T.c.inkSoft)
                    r.mensaje?.takeIf { it.isNotBlank() }?.let { Text("“$it”", style = soft, fontStyle = FontStyle.Italic, color = T.c.inkSoft) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = { answer(r, true) }) { Text("Aceptar") }
                        OutlinedButton(enabled = !busy, onClick = { answer(r, false) }) { Text("Rechazar", color = T.c.danger) }
                    }
                }
            }
        }

        item { SectionTitle("Elige el grupo") }
        val groups = store.classes.groupBy { it.group ?: "Sin grupo" }.toSortedMap()
        if (groups.isEmpty()) item { Text("Aún no tienes grupos asignados.", color = T.c.inkSoft) }
        items(groups.entries.toList(), key = { "g" + it.key }) { (name, classes) ->
            val n = free.count { it.grupo == name }
            Row(Modifier.fillMaxWidth().card { onGroup(name to classes.first().id) }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Groups, null, tint = T.c.primary)
                Column(Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.Bold)
                    Text(classes.map { it.name }.sorted().joinToString(", "), style = MaterialTheme.typography.bodySmall,
                         color = T.c.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (n > 0) Pill(if (n == 1) "1 libre" else "$n libres")
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = T.c.inkSoft)
            }
        }
        item { Hint("Ahí ves las materias del grupo y mueves una de tus clases solo por un día.") }

        val sent = requests.filter { r -> incoming.none { it.id == r.id } }
        if (sent.isNotEmpty()) {
            item { SectionTitle("Historial") }
            items(sent, key = { "r" + it.id }) { r ->
                Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.bloqueDe?.clase?.materia?.nombre.orEmpty()} ↔ ${r.bloquePara?.clase?.materia?.nombre.orEmpty()}")
                        Text("${dayNumber(r.fechaDe)} · con ${r.para?.nombre ?: r.de?.nombre.orEmpty()}",
                             style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                    }
                    Text(mapOf("pendiente" to "Pendiente", "aceptada" to "Aceptada", "rechazada" to "Rechazada")[r.estado] ?: r.estado,
                         style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                         color = when (r.estado) { "aceptada" -> T.c.primary; "rechazada" -> T.c.danger; else -> T.c.warn })
                }
            }
        }
    }
}

/** Paso 2: las materias del grupo. Las tuyas se tocan para moverlas; las demás solo se muestran. */
@Composable
private fun GroupSubjects(store: Store, free: List<FreeSlot>, blocks: List<GroupBlock>?, error: String?, onSubject: (List<GroupBlock>) -> Unit) {
    val bySubject = blocks.orEmpty().groupBy { it.materia + "|" + it.maestroId }.values.sortedBy { it.first().materia }
    val (mine, others) = bySubject.partition { it.first().maestroId == store.userId }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        if (free.isNotEmpty()) {
            item { SectionTitle("Horarios libres") }
            items(free, key = { "f" + it.bloqueId + it.fecha }) { f ->
                Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.EventAvailable, null, tint = T.c.primary)
                    Column {
                        Text("${dayNumber(f.fecha)}, ${hm(f.inicio)}–${hm(f.fin)}", fontWeight = FontWeight.SemiBold)
                        Text("Se canceló ${f.materia}", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                    }
                }
            }
            item { Hint("Elige una de tus materias para pasarla a uno de estos horarios.") }
        }
        if (blocks == null) {
            item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
            return@LazyColumn
        }
        item { SectionTitle("Tus materias") }
        if (mine.isEmpty()) item { Text("No das clases en este grupo.", color = T.c.inkSoft) }
        items(mine, key = { "m" + it.first().bloqueId }) { bs ->
            Row(Modifier.fillMaxWidth().card { onSubject(bs) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(bs.first().materia, fontWeight = FontWeight.Bold)
                    Text(scheduleText(bs), style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = T.c.inkSoft)
            }
        }
        item { Hint("Toca la que quieras cambiar.") }
        if (others.isNotEmpty()) {
            item { SectionTitle("Otras materias del grupo") }
            items(others, key = { "o" + it.first().bloqueId }) { bs ->
                Column(Modifier.fillMaxWidth().card()) {
                    Text(bs.first().materia)
                    Text(listOfNotNull(bs.first().maestro, scheduleText(bs)).joinToString(" · "),
                         style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
            }
        }
    }
}

/** Paso 3: qué día y a dónde. Un horario libre se toma al instante; la clase de otro maestro se le pide. */
@Composable
private fun MoveClass(store: Store, mine: List<GroupBlock>, group: List<GroupBlock>, free: List<FreeSlot>, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now(SCHOOL_TZ)
    var day by remember { mutableStateOf<ClassSession?>(null) }
    var target by remember { mutableStateOf<Target?>(null) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    var showWeek by remember { mutableStateOf(false) }

    // Con qué se puede cambiar: lo del mismo día va primero; el resto de la semana solo si el maestro lo pide.
    val (same, rest) = remember(day) {
        val d = day?.let { LocalDate.parse(it.fecha) } ?: return@remember emptyList<Target>() to emptyList()
        val monday = d.minusDays((d.dayOfWeek.value - 1).toLong())
        val week = (0..6L).map { monday.plusDays(it).toString() }.toSet()
        val swaps = sessions(group.filter { it.maestroId != null && it.maestroId != store.userId }, today).map { Target(swap = it) }
        (free.filter { it.fecha >= today.toString() }.map { Target(free = it) } + swaps)
            .filter { it.fecha in week }
            .sortedWith(compareBy({ it.fecha }, { it.inicio }))
            .partition { it.fecha == d.toString() }
    }

    @Composable
    fun TargetRow(t: Target, withDay: Boolean) {
        val whenText = if (withDay) "${dayNumber(t.fecha)}, " else ""
        Row(Modifier.fillMaxWidth().card { target = t }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (t.free != null) {
                    Text("$whenText${hm(t.inicio)}–${hm(t.fin)} · Horario libre", fontWeight = FontWeight.SemiBold)
                    Text("Se canceló ${t.free.materia}", style = MaterialTheme.typography.bodySmall, color = T.c.primary)
                } else {
                    Text("$whenText${hm(t.inicio)}–${hm(t.fin)} · ${t.swap!!.materia}", fontWeight = FontWeight.SemiBold)
                    Text(t.swap.maestro.orEmpty(), style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
            }
            if (target == t) Icon(Icons.Filled.CheckCircle, "Elegida", tint = T.c.primary)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("1. ¿Qué día?") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sessions(mine, today), key = { it.bloque + it.fecha }) { s ->
                    val on = day == s
                    Column(Modifier.background(if (on) T.c.primary else T.c.card, RoundedCornerShape(12.dp))
                               .clickable { day = s; target = null; showWeek = false }.padding(horizontal = 14.dp, vertical = 10.dp),
                           horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(dayNumber(s.fecha), fontWeight = FontWeight.SemiBold, color = if (on) Color.White else T.c.ink)
                        Text(hm(s.inicio), style = MaterialTheme.typography.bodySmall, color = if (on) Color.White else T.c.inkSoft)
                    }
                }
            }
        }

        val d = day ?: return@LazyColumn
        item { SectionTitle("2. ¿Con cuál la cambias? · ${dayNumber(d.fecha)}") }
        if (same.isEmpty()) item { Text("Ese día no hay otras clases del grupo ni horarios libres.", color = T.c.inkSoft) }
        items(same, key = { "s" + (it.free?.bloqueId ?: it.swap!!.bloque) + it.fecha }) { TargetRow(it, withDay = false) }
        if (!showWeek) item {
            TextButton(onClick = { showWeek = true }) {
                Icon(Icons.Filled.CalendarMonth, null, tint = T.c.inkSoft); Text("  Ver otros días de la semana", color = T.c.inkSoft)
            }
        }
        item { Hint("Si eliges la clase de otro maestro, le llega la solicitud y se cambian cuando acepte. Un horario libre se toma al instante.") }
        if (showWeek) {
            item { SectionTitle("Otros días de la semana") }
            if (rest.isEmpty()) item { Text("No hay más clases del grupo esa semana.", color = T.c.inkSoft) }
            items(rest, key = { "w" + (it.free?.bloqueId ?: it.swap!!.bloque) + it.fecha }) { TargetRow(it, withDay = true) }
        }

        val t = target ?: return@LazyColumn
        item { SectionTitle("3. Confirma") }
        item {
            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val from = "${dayNumber(d.fecha).lowercase()} a las ${hm(d.inicio)}"
                val dia = dayNumber(d.fecha).lowercase()
                Text(when {
                    t.fecha == d.fecha && t.free != null -> "El $dia, tu clase de las ${hm(d.inicio)} pasa a las ${hm(t.inicio)}. Tus alumnos reciben el aviso."
                    t.fecha == d.fecha -> "Le propones a ${t.swap!!.maestro ?: "el maestro"} intercambiar el $dia: tu clase de las ${hm(d.inicio)} por su clase de ${t.swap.materia} de las ${hm(t.inicio)}."
                    t.free != null -> "Tu clase del $from pasa al ${dayNumber(t.fecha).lowercase()} a las ${hm(t.inicio)}. Tus alumnos reciben el aviso."
                    else -> "Le propones a ${t.swap!!.maestro ?: "el maestro"} cambiar tu clase del $from por su clase de ${t.swap.materia} del ${dayNumber(t.fecha).lowercase()} a las ${hm(t.inicio)}."
                })
                if (t.swap != null) OutlinedTextField(message, { message = it }, label = { Text("Mensaje para el maestro (opcional)") }, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = T.c.danger) }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            if (t.free != null) {
                                store.rpcText("adelantar_clase", buildJsonObject {
                                    put("p_hueco", t.free.bloqueId); put("p_fecha", t.free.fecha); put("p_mi_bloque", d.bloque); put("p_mi_fecha", d.fecha)
                                })
                                Toast.makeText(context, "Clase movida. Tus alumnos ya tienen el aviso.", Toast.LENGTH_LONG).show()
                            } else {
                                val s = t.swap!!
                                store.rpcText("solicitar_intercambio", buildJsonObject {
                                    put("p_mi_bloque", d.bloque); put("p_mi_fecha", d.fecha)
                                    put("p_su_bloque", s.bloque); put("p_su_fecha", s.fecha); put("p_mensaje", message)
                                })
                                Toast.makeText(context, "Solicitud enviada a ${s.maestro ?: "el maestro"}.", Toast.LENGTH_LONG).show()
                            }
                            onDone()
                        } catch (e: Exception) { error = e.message }
                        busy = false
                    }
                }) { Text(if (busy) "Enviando…" else if (t.free != null) "Mover clase" else "Enviar solicitud", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
