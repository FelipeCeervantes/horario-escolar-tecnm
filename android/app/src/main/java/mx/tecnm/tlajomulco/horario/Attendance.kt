package mx.tecnm.tlajomulco.horario

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.OffsetDateTime
import java.time.ZoneId

// Asistencia de alumnos (supabase/11_asistencia_alumnos.sql). Igual que en iOS.
// El alumno escanea el mismo QR fijo del aula cuando su maestro ya registró su llegada;
// el maestro ve la lista de su clase y pone o quita a alguien a mano. Solo se guarda la hora.

/** Un alumno de la lista de una clase y, si marcó, a qué hora y cómo (QR o a mano). */
@Serializable
data class ListEntry(
    @SerialName("alumno_id") val alumnoId: String,
    val nombre: String,
    @SerialName("num_control") val numControl: String? = null,
    val marcado: String? = null,
    val origen: String? = null,
) {
    val present get() = marcado != null
    val time: String?
        get() = marcado?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).toLocalTime() }.getOrNull() }
            ?.let { hm(it.hour * 60 + it.minute) }
}

suspend fun Store.classList(slotId: String): List<ListEntry> =
    json.decodeFromString(rpcText("lista_de_clase", buildJsonObject { put("p_bloque", slotId) }))

suspend fun Store.setPresent(slotId: String, studentId: String, present: Boolean) {
    rpcText("corregir_asistencia", buildJsonObject { put("p_bloque", slotId); put("p_alumno", studentId); put("p_presente", present) })
}

/** La lista de asistencia de la clase de ahora, para el maestro: quién marcó y a qué hora; se corrige con la casilla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttendanceSheet(store: Store, entry: Entry, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<ListEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }   // alumno que se está corrigiendo
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        try { list = store.classList(entry.slot.id); error = null } catch (e: Exception) { error = e.message ?: "No se pudo cargar la lista" }
    }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = T.c.paper) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Asistencia", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = T.c.ink)
                    Text(entry.subject.name + (entry.subject.group?.let { " · $it" } ?: ""), color = T.c.inkSoft,
                         maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, "Actualizar") }
            }
            list?.let { l ->
                val n = l.count { it.present }
                Text("$n de ${l.size} marcaron", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = T.c.primary)
            }
            Text("Los alumnos marcan escaneando el QR del aula. Marca o quita a alguien con la casilla.",
                 style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
            error?.let { Detail(Icons.Filled.Warning, it) }
            val l = list
            when {
                l == null && error == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                l != null && l.isEmpty() -> Text("Todavía no hay alumnos inscritos en esta clase.", color = T.c.inkSoft)
                l != null -> LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(l, key = { it.alumnoId }) { a ->
                        Row(Modifier.fillMaxWidth().card {
                                if (busy == null) {
                                    busy = a.alumnoId
                                    scope.launch {
                                        try { store.setPresent(entry.slot.id, a.alumnoId, !a.present); list = store.classList(entry.slot.id) }
                                        catch (e: Exception) { error = e.message }
                                        busy = null
                                    }
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.nombre, fontWeight = FontWeight.SemiBold, color = T.c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(a.numControl, a.time?.let { t -> if (a.origen == "maestro") "a mano" else "QR · $t" })
                                         .joinToString(" · ").ifEmpty { "Sin marcar" },
                                     style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (busy == a.alumnoId) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else Checkbox(a.present, null)
                        }
                    }
                }
            }
        }
    }
}

/** Chip del alumno cuando ya marcó: "✓ Tu asistencia · 7:12". */
@Composable
fun MarkedChip(text: String) {
    Row(Modifier.background(T.c.primary.copy(alpha = 0.12f), CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.HowToReg, null, tint = T.c.primary, modifier = Modifier.size(18.dp))
        Text("  $text", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = T.c.primary)
    }
}
