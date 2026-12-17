package mx.tecnm.tlajomulco.horario

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.Html
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// MARK: Lo que regresa Moodle de una tarea

@Serializable data class MFile(val filename: String, val fileurl: String, val filesize: Long? = null)

@Serializable
data class Assignment(
    val id: Int,
    val cmid: Int,
    val name: String,
    val duedate: Long = 0,
    val intro: String? = null,
    val introattachments: List<MFile> = emptyList(),
    val submissiondrafts: Int = 0,
    val requiresubmissionstatement: Int = 0,
    val submissionstatement: String? = null,
    val configs: List<Config> = emptyList(),
) {
    @Serializable data class Config(val plugin: String, val subtype: String, val name: String, val value: String)

    private fun config(plugin: String, name: String) =
        configs.firstOrNull { it.subtype == "assignsubmission" && it.plugin == plugin && it.name == name }?.value
    val acceptsFiles get() = config("file", "enabled") == "1"
    val maxFiles get() = config("file", "maxfilesubmissions")?.toIntOrNull() ?: 1
    val maxBytes get() = config("file", "maxsubmissionsizebytes")?.toLongOrNull() ?: 0
}

@Serializable
data class SubmissionStatus(val lastattempt: Last? = null, val feedback: Feedback? = null) {
    @Serializable data class Last(val submission: Sub? = null, val teamsubmission: Sub? = null, val canedit: Boolean? = null)
    @Serializable data class Sub(val status: String = "", val plugins: List<Plugin> = emptyList())
    @Serializable data class Plugin(val type: String, val fileareas: List<Area> = emptyList()) {
        @Serializable data class Area(val files: List<MFile> = emptyList())
    }
    @Serializable data class Feedback(val gradefordisplay: String? = null)

    val submission get() = lastattempt?.teamsubmission ?: lastattempt?.submission
    val files get() = submission?.plugins.orEmpty().filter { it.type == "file" }.flatMap { it.fileareas }.flatMap { it.files }
}

@Serializable private data class CoursesByField(val courses: List<C>) {
    @Serializable data class C(val categoryname: String? = null, val contacts: List<Contact> = emptyList())
    @Serializable data class Contact(val fullname: String)
}
@Serializable private data class AssignList(val courses: List<C>) {
    @Serializable data class C(val assignments: List<Assignment> = emptyList())
}
@Serializable private data class Warning(val message: String? = null)
@Serializable private data class Uploaded(val itemid: Long)

/** Lo que se necesita para mostrar una tarea y su portada. */
data class AssignmentInfo(val assignment: Assignment, val status: SubmissionStatus, val teachers: String, val career: String)

suspend fun assignmentInfo(ctx: Context, assignId: Int, courseId: Int): AssignmentInfo = coroutineScope {
    val t = TecTlajo.token(ctx) ?: throw TecTlajo.Expired()
    val list = async { TecTlajo.call<AssignList>(t, "mod_assign_get_assignments", listOf("courseids[0]" to "$courseId")) }
    val status = async { TecTlajo.call<SubmissionStatus>(t, "mod_assign_get_submission_status", listOf("assignid" to "$assignId")) }
    val course = async {
        runCatching { TecTlajo.call<CoursesByField>(t, "core_course_get_courses_by_field", listOf("field" to "id", "value" to "$courseId")) }.getOrNull()
    }
    val a = list.await().courses.flatMap { it.assignments }.firstOrNull { it.id == assignId }
        ?: throw ApiError("Esta tarea ya no está disponible en TecTlajo")
    val c = course.await()?.courses?.firstOrNull()
    AssignmentInfo(a, status.await(), c?.contacts.orEmpty().joinToString(", ") { it.fullname }, c?.categoryname.orEmpty())
}

/**
 * Descarga un archivo de la plataforma (necesita el token) para abrirlo en el teléfono.
 * Se guarda en caché por archivo: la segunda vez abre al instante.
 */
suspend fun downloadFile(ctx: Context, f: MFile): File = withContext(Dispatchers.IO) {
    // Carpeta estable por dirección del archivo (djb2), para no mezclar dos archivos con el mismo nombre.
    val key = f.fileurl.fold(5381UL) { h, c -> h * 33UL + c.code.toULong() }
    val dir = File(ctx.cacheDir, "archivos/$key").apply { mkdirs() }
    val dest = File(dir, f.filename.replace('/', '_'))
    if (dest.exists() && dest.length() > 0) return@withContext dest
    val t = TecTlajo.token(ctx) ?: throw TecTlajo.Expired()
    val sep = if ('?' in f.fileurl) '&' else '?'
    val c = (URL("${f.fileurl}${sep}token=${enc(t)}").openConnection() as HttpURLConnection).timeouts(read = 60_000)
    // Si el token venció, Moodle regresa un JSON de error en lugar del archivo.
    if (c.contentType?.startsWith("application/json") == true) {
        TecTlajo.check(c.inputStream.bufferedReader().use { it.readText() })
    }
    val tmp = File(dir, dest.name + ".part")
    c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
    tmp.renameTo(dest)
    dest
}

/** Abre un archivo con la app que corresponda (visor de PDF, Word…). */
fun openFile(ctx: Context, file: File): String? {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.archivos", file)
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    return try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (_: ActivityNotFoundException) {
        "No hay una app para abrir este archivo"
    }
}

/**
 * Sube los archivos a un borrador, los guarda como la entrega y, si la tarea lo pide, la manda a calificar.
 * Lo que se suba reemplaza los archivos que ya estaban en la entrega.
 */
suspend fun submitAssignment(ctx: Context, a: Assignment, files: List<File>, accept: Boolean) {
    val t = TecTlajo.token(ctx) ?: throw TecTlajo.Expired()
    val text = withContext(Dispatchers.IO) {
        val b = "horario-${System.nanoTime()}"
        // Subir fotos con mala señal tarda: 2 minutos de espera antes de avisar que no se pudo.
        val c = (URL("${TecTlajo.SITE}/webservice/upload.php").openConnection() as HttpURLConnection).timeouts(read = 120_000)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$b")
        c.outputStream.buffered().use { o ->
            fun field(name: String, value: String) = o.write("--$b\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
            field("token", t); field("filearea", "draft"); field("itemid", "0")
            files.forEachIndexed { i, f ->
                o.write(("--$b\r\nContent-Disposition: form-data; name=\"file_${i + 1}\"; filename=\"${f.name.replace("\"", "")}\"\r\n" +
                         "Content-Type: application/octet-stream\r\n\r\n").toByteArray())
                f.inputStream().use { it.copyTo(o) }
                o.write("\r\n".toByteArray())
            }
            o.write("--$b--\r\n".toByteArray())
        }
        TecTlajo.check((if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty())
    }
    val item = json.decodeFromString<List<Uploaded>>(text).firstOrNull()?.itemid ?: throw ApiError("TecTlajo no recibió el archivo")
    TecTlajo.call<List<Warning>>(t, "mod_assign_save_submission",
        listOf("assignmentid" to "${a.id}", "plugindata[files_filemanager]" to "$item"))
        .firstOrNull()?.let { throw ApiError(it.message ?: "TecTlajo no guardó la entrega") }
    // Con "requiere confirmar envío", lo guardado queda como borrador hasta mandarlo a calificar.
    if (a.submissiondrafts == 1) {
        TecTlajo.call<List<Warning>>(t, "mod_assign_submit_for_grading",
            listOf("assignmentid" to "${a.id}", "acceptsubmissionstatement" to if (accept) "1" else "0"))
            .firstOrNull()?.let { throw ApiError(it.message ?: "TecTlajo no envió la tarea") }
    }
}

/** Texto plano de las indicaciones (Moodle las guarda en HTML). */
/// Sin el "￼" que pone Android en lugar de cada <img>: salía como un cuadrito vacío (las imágenes se muestran aparte).
/// Convertir HTML es lento y las pantallas lo piden en cada redibujo: se recuerda el resultado de los últimos textos.
fun plainText(html: String): String = plainCache.get(html)
    ?: Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().replace("￼", "").trim().also { plainCache.put(html, it) }

private val plainCache = android.util.LruCache<String, String>(300)

// MARK: Pantalla de la tarea

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssignmentScreen(store: Store, task: TaskItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<AssignmentInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload) {
        val a = task.assignId ?: return@LaunchedEffect
        val c = task.courseId ?: return@LaunchedEffect
        try { info = assignmentInfo(ctx, a, c); error = null } catch (e: Exception) { error = e.message ?: "No se pudo cargar la tarea" }
    }
    if (submitting && info != null) {
        SubmitScreen(store, task, info!!) { sent ->
            submitting = false
            if (sent) { reload++; store.launch { store.syncTecTlajo() } }
        }
        return
    }
    BackHandler(onBack = onBack)

    Scaffold(topBar = {
        TopAppBar(title = { Text("Tarea", fontWeight = FontWeight.Bold) },
                  navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                   verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    task.course?.let { Text(it, fontWeight = FontWeight.SemiBold, color = T.c.primary) }
                    Text(task.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Desde "Mis materias" la tarea puede no tener fecha guardada: se usa la de la plataforma.
                        val due = info?.assignment?.duedate?.let { if (it > 0) it * 1000 else null } ?: task.due.takeIf { info == null }
                        Detail(Icons.Filled.Schedule, due?.let { "Entrega: " + taskDueText(it) } ?: "Sin fecha de entrega")
                        info?.status?.submission?.status?.takeIf { it.isNotEmpty() }?.let { s ->
                            val color = when (s) { "submitted" -> T.c.primary; "draft" -> T.c.warn; else -> T.c.inkSoft }
                            Text(statusText(s), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color,
                                 modifier = Modifier.background(color.copy(alpha = 0.14f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                    info?.status?.feedback?.gradefordisplay?.takeIf { it.isNotBlank() }?.let {
                        Detail(Icons.Filled.Star, "Calificación: ${plainText(it)}", MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            error?.let { item { Detail(Icons.Filled.Warning, it) } }

            val a = info?.assignment
            if (a == null) {
                if (error == null) item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
            } else {
                val intro = a.intro?.let(::plainText).orEmpty()
                if (intro.isNotEmpty()) item {
                    Section("Indicaciones") { Text(intro) }
                }
                if (a.introattachments.isNotEmpty()) item {
                    Section("Archivos del maestro") {
                        a.introattachments.forEach { f -> FileRow(f, Icons.Filled.Description) }
                    }
                }
                item {
                    val sent = info?.status?.files.orEmpty()
                    Section("Tu entrega") {
                        if (sent.isEmpty()) Text("Todavía no has subido archivos.", color = T.c.inkSoft)
                        sent.forEach { f -> FileRow(f, Icons.Filled.InsertDriveFile) }
                        when {
                            !a.acceptsFiles -> Text("Esta tarea no recibe archivos desde la plataforma.", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                            info?.status?.lastattempt?.canedit == false -> Text("La tarea ya no acepta cambios.", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                            else -> Button(onClick = { submitting = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Upload, null); Text(if (sent.isEmpty()) "  Agregar entrega" else "  Cambiar entrega", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            task.link?.let { link -> item {
                TextButton(onClick = { uri.openUri(link) }) { Icon(Icons.Filled.OpenInBrowser, null); Text("  Abrir en TecTlajo") }
            } }
        }
    }
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = T.c.inkSoft)
        content()
    }
}

/** Un archivo de TecTlajo: lo descarga con indicador de carga y lo abre. `title` muestra otro nombre (p. ej. de una página). */
@Composable
fun FileRow(f: MFile, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    TextButton(enabled = !loading, modifier = Modifier.fillMaxWidth(), onClick = {
        loading = true; failed = null
        scope.launch {
            try { openFile(ctx, downloadFile(ctx, f))?.let { failed = it } } catch (e: Exception) { failed = e.message ?: "No se pudo abrir" }
            loading = false
        }
    }) {
        Icon(icon, null)
        Text("  ${title ?: f.filename}", modifier = Modifier.weight(1f), maxLines = 2)
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
    failed?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = T.c.danger) }
}

private fun statusText(s: String) =
    mapOf("submitted" to "Entregada", "draft" to "Borrador", "new" to "Sin entregar", "reopened" to "Reabierta")[s] ?: s
