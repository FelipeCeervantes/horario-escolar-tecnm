package mx.tecnm.tlajomulco.horario

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

// Jefes de grupo (supabase/10_jefes_grupo.sql): avisos al grupo y votaciones. No pueden anular clases. Igual que en iOS.

/** Un aviso del jefe de grupo; si trae opciones, es una votación. */
@Serializable
data class GroupPost(
    val id: String,
    @SerialName("grupo_id") val grupoId: String,
    @SerialName("autor_id") val autorId: String? = null,
    val texto: String,
    val opciones: List<String>? = null,
    val cierra: String? = null,
    val creado: String,
    val grupo: Name? = null,
    val autor: Name? = null,
) {
    val isPoll get() = !opciones.isNullOrEmpty()
    val closes: OffsetDateTime? get() = cierra?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    val isOpen get() = closes?.isAfter(OffsetDateTime.now()) ?: true
    val created: OffsetDateTime get() = runCatching { OffsetDateTime.parse(creado) }.getOrDefault(OffsetDateTime.now())
}

@Serializable data class LeaderGroup(val id: String, val nombre: String)
@Serializable data class MyVote(@SerialName("aviso_id") val avisoId: String, val opcion: Int)
@Serializable data class VoteCount(val opcion: Int, val votos: Int)

// MARK: Tarjeta (horario de alumnos y maestros del grupo)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupPostCard(store: Store, post: GroupPost, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf(mapOf<Int, Int>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val mine = store.myVotes[post.id]
    val isAuthor = post.autorId == store.userId
    val showResults = mine != null || !post.isOpen || isAuthor
    val total = counts.values.sum().coerceAtLeast(1)
    LaunchedEffect(post.id) { if (post.isPoll) counts = runCatching { store.voteCounts(post) }.getOrDefault(emptyMap()) }

    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().background(T.c.card, shape).border(1.dp, T.c.primary.copy(alpha = 0.3f), shape)
               .combinedClickable(onClick = {}, onLongClick = { if (isAuthor) deleting = true }).padding(12.dp),
           verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(38.dp).background(T.c.primary.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (post.isPoll) Icons.Filled.BarChart else Icons.Filled.VerifiedUser, null, tint = T.c.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text((if (post.isPoll) "Votación" else "Jefe de grupo") + " · " + post.grupo?.nombre.orEmpty(),
                     style = MaterialTheme.typography.labelMedium, color = T.c.inkSoft)
                Text(post.texto, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = T.c.ink)
                Text(listOfNotNull(post.autor?.nombre, android.text.format.DateUtils.getRelativeTimeSpanString(post.created.toInstant().toEpochMilli()).toString())
                         .joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = T.c.inkSoft)
            }
        }
        post.opciones?.takeIf { it.isNotEmpty() }?.let { options ->
            options.forEachIndexed { i, o ->
                val enabled = !busy && post.isOpen && !store.isTeacher
                Box(Modifier.fillMaxWidth().height(40.dp).background(T.c.paper, RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) {
                            busy = true; error = null
                            scope.launch {
                                try { store.vote(post, i); counts = store.voteCounts(post) } catch (e: Exception) { error = e.message }
                                busy = false
                            }
                        }) {
                    if (showResults) {
                        // La barra crece suave cuando llegan los resultados o cambia un voto.
                        val part by androidx.compose.animation.core.animateFloatAsState(
                            (counts[i] ?: 0).toFloat() / total, androidx.compose.animation.core.tween(450), label = "votos")
                        Box(Modifier.fillMaxHeight().fillMaxWidth(part)
                                .background(T.c.primary.copy(alpha = if (mine == i) 0.28f else 0.12f), RoundedCornerShape(10.dp)))
                    }
                    Row(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (mine == i) { Icon(Icons.Filled.CheckCircle, null, tint = T.c.primary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
                        Text(o, Modifier.weight(1f), color = T.c.ink)
                        if (showResults) Text("${counts[i] ?: 0}", style = MaterialTheme.typography.bodyMedium, color = T.c.inkSoft)
                    }
                }
            }
            Text(if (post.isOpen) (post.closes?.let { "Cierra " + it.atZoneSameInstant(SCHOOL_TZ).format(DateTimeFormatter.ofPattern("EEEE H:mm", es)) } ?: "Abierta") +
                     (if (mine == null) "" else " · Puedes cambiar tu voto")
                 else "Votación cerrada", style = MaterialTheme.typography.labelSmall, color = T.c.inkSoft)
            error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = T.c.danger) }
        }
    }
    if (deleting) {
        AlertDialog(onDismissRequest = { deleting = false }, containerColor = T.c.card,
                    title = { Text(if (post.isPoll) "¿Borrar la votación?" else "¿Borrar el aviso?") },
                    text = { Text("Deja de verse para todo el grupo.") },
                    confirmButton = { TextButton(onClick = { deleting = false; scope.launch { runCatching { store.deleteGroupPost(post.id) } } }) { Text("Borrar", color = T.c.danger) } },
                    dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } })
    }
}

// MARK: Formulario del jefe

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupPostSheet(store: Store, poll: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var group by remember { mutableStateOf(store.leaderGroups.firstOrNull()) }
    var text by remember { mutableStateOf("") }
    var isPoll by remember { mutableStateOf(poll) }
    val options = remember { mutableStateListOf("", "") }
    var closesIn by remember { mutableIntStateOf(24) }   // horas; 0 = no cierra sola
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val clean = options.map { it.trim() }.filter { it.isNotEmpty() }
    val ready = group != null && text.isNotBlank() && (!isPoll || clean.size >= 2)

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = T.c.card) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
               verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (isPoll) "Nueva votación" else "Avisar a mi grupo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
            if (store.leaderGroups.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    store.leaderGroups.forEach { g -> FilterChip(group == g, { group = g }, { Text(g.nombre) }) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Es una votación", Modifier.weight(1f), color = T.c.ink)
                Switch(isPoll, { isPoll = it })
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                              label = { Text(if (isPoll) "Pregunta" else "Mensaje para el grupo") },
                              placeholder = { Text(if (isPoll) "¿Qué día hacemos el convivio?" else "Mañana traer bata") })
            if (isPoll) {
                SectionTitle("Opciones")
                options.forEachIndexed { i, o ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(o, { options[i] = it }, Modifier.weight(1f), singleLine = true, label = { Text("Opción ${i + 1}") })
                        if (options.size > 2) IconButton(onClick = { options.removeAt(i) }) { Icon(Icons.Filled.Close, "Quitar opción") }
                    }
                }
                if (options.size < 6) TextButton(onClick = { options.add("") }) { Icon(Icons.Filled.Add, null); Text("  Agregar opción") }
                SectionTitle("Cierra")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2 to "En 2 h", 24 to "En 1 día", 72 to "En 3 días", 0 to "No cierra").forEach { (h, label) ->
                        FilterChip(closesIn == h, { closesIn = h }, { Text(label) })
                    }
                }
                Text("Cada alumno vota una vez y puede cambiar su voto mientras siga abierta. Nadie ve quién votó qué.",
                     style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
            }
            Text("Le llega a todos los alumnos del grupo y lo ven sus maestros. Los jefes de grupo no pueden cancelar clases; eso lo avisa el maestro.",
                 style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
            error?.let { Text(it, color = T.c.danger) }
            Button(enabled = ready && !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                val g = group ?: return@Button
                busy = true; error = null
                scope.launch {
                    try {
                        store.postToGroup(g.id, text.trim(), if (isPoll) clean else null,
                                          if (isPoll && closesIn > 0) OffsetDateTime.now().plusHours(closesIn.toLong()) else null)
                        onClose()
                    } catch (e: Exception) { error = e.message }
                    busy = false
                }
            }) { Text(if (busy) "Enviando…" else "Enviar", fontWeight = FontWeight.SemiBold) }
        }
    }
}
