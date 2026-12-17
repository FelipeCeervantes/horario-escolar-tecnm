package mx.tecnm.tlajomulco.horario

import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// MARK: Lo que regresa Moodle de un curso

@Serializable data class CourseSection(val id: Int, val name: String, val summary: String? = null, val modules: List<Module> = emptyList())

@Serializable
data class Module(
    val id: Int,                 // cmid
    val name: String,
    val modname: String,
    val instance: Int? = null,
    val url: String? = null,
    val description: String? = null,
    val uservisible: Boolean? = null,
    val availabilityinfo: String? = null,
    val contents: List<Content> = emptyList(),
) {
    @Serializable data class Content(val filename: String? = null, val fileurl: String? = null, val filesize: Long? = null, val type: String? = null)
    /** Archivos descargables del módulo (recurso, carpeta, página). */
    val files get() = contents.mapNotNull { c ->
        if (c.type == "file" && c.filename != null && c.fileurl != null) MFile(c.filename, c.fileurl, c.filesize) else null
    }
}

@Serializable private data class GradeItems(val usergrades: List<U> = emptyList()) {
    @Serializable data class U(val gradeitems: List<Item> = emptyList())
    @Serializable data class Item(val id: Int, val itemname: String? = null, val itemtype: String = "", val gradeformatted: String? = null)
}

@Serializable data class Discussions(val discussions: List<D> = emptyList()) {
    @Serializable data class D(val id: Int, val discussion: Int, val name: String, val message: String = "",
                               val userfullname: String? = null, val created: Long = 0, val numreplies: Int? = null, val pinned: Boolean? = null)
}

@Serializable data class Posts(val posts: List<P> = emptyList()) {
    @Serializable data class P(val id: Int, val subject: String = "", val message: String = "", val timecreated: Long = 0,
                               val parentid: Int? = null, val author: Author? = null, val attachments: List<Attachment> = emptyList(),
                               val capabilities: Caps? = null)
    @Serializable data class Author(val fullname: String? = null)
    @Serializable data class Attachment(val filename: String, val url: String)
    @Serializable data class Caps(val reply: Boolean? = null)
}

@Serializable private data class CanAdd(val status: Boolean = false)
@Serializable private data class NewPost(val postid: Int? = null)
@Serializable private data class NewDiscussion(val discussionid: Int? = null)

/** El texto del alumno como HTML sencillo (Moodle guarda los mensajes en HTML). */
private fun moodleHtml(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").split("\n").joinToString("") { "<p>$it</p>" }

/** "hace 2 días", "ayer"… para fechas de Moodle. */
private fun whenText(t: Long) = DateUtils.getRelativeTimeSpanString(t * 1000).toString()

private fun token(ctx: Context) = TecTlajo.token(ctx) ?: throw TecTlajo.Expired()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Screen(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, onRefresh: (suspend () -> Unit)? = null,
                   content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(title, fontWeight = FontWeight.Bold, maxLines = 1) },
                  navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
                  actions = { actions() })
    }) { pad ->
        PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; onRefresh?.invoke(); refreshing = false } },
                         modifier = Modifier.padding(pad).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable private fun Loading() = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }

// MARK: Elegir mis materias

/** Para mover cursos entre "Mis materias" y "Otros cursos" (la plataforma muestra también los de semestres pasados). */
@Composable
fun OtherCoursesScreen(store: Store, onBack: () -> Unit) {
    val mine = store.myCourses.map { it.id }.toSet()
    Screen("Cursos de TecTlajo", onBack, onRefresh = { store.syncTecTlajo() }) {
        items(store.tecCourses, key = { it.id }) { c ->
            Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold)
                    Text(if (c.current) "En curso" else "De otro periodo", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
                Switch(c.id in mine, { store.setInMyCourses(c, it) })
            }
        }
        item {
            Text("Activa solo las materias que llevas este semestre. Sus tareas son las que aparecen en Tareas.",
                 style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
        }
    }
}

// MARK: Texto con imágenes (banners y portaditas que pone el maestro)

/** Las imágenes (<img>) de un texto de Moodle, listas para bajarse con la sesión: la plataforma solo las da por webservice/pluginfile.php con el token. */
fun htmlImages(html: String, token: String?): List<String> {
    if (token == null || "<img" !in html) return emptyList()
    return Regex("""<img[^>]*\ssrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html).mapNotNull { m ->
        var s = m.groupValues[1].replace("&amp;", "&")
        if (!s.startsWith("http")) return@mapNotNull null
        // Con "/" al final: si no, "https://ead.tlajomulco.tecnm.mx.otro.com" también pasaría y se llevaría el token.
        if (s.startsWith(TecTlajo.SITE + "/") && "/pluginfile.php" in s) {
            if ("/webservice/pluginfile.php" !in s) s = s.replace("/pluginfile.php", "/webservice/pluginfile.php")
            s += (if ("?" in s) "&" else "?") + "token=" + token
        }
        s
    }.toList()
}

// Caché en memoria medida en KB (hasta 1/8 de la memoria de la app): 24 imágenes grandes podían agotarla.
// ponytail: si las materias traen muchas imágenes grandes, bajar a disco.
private val imageCache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024 + 1
}

/** Baja y muestra una imagen (reducida a ~1200 px de ancho para no gastar memoria). Si falla, no muestra nada. */
@Composable
private fun NetImage(url: String) {
    val img by produceState(imageCache.get(url), url) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = URL(url).openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
                    .getInputStream().use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1200) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }?.also { imageCache.put(url, it) }
    }
    img?.let { Image(it, null, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.FillWidth) }
}

@Composable
private fun HtmlBlock(html: String, color: androidx.compose.ui.graphics.Color = T.c.ink) {
    val ctx = LocalContext.current
    val token = TecTlajo.token(ctx)
    // Buscar las imágenes y limpiar el HTML una vez por texto, no en cada redibujo al deslizar.
    val images = remember(html, token) { htmlImages(html, token) }
    val text = remember(html) { plainText(html) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        images.forEach { NetImage(it) }
        text.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = color) }
    }
}

// MARK: Buscar e inscribirse (igual que en iOS)

@Serializable private data class FoundCourses(val courses: List<C> = emptyList()) {
    @Serializable data class C(val id: Int, val fullname: String, val categoryname: String? = null,
                               val contacts: List<Contact> = emptyList(), val enrollmentmethods: List<String> = emptyList()) {
        /** "self" = el alumno se puede inscribir solo (con o sin clave del maestro). */
        val selfEnrol get() = "self" in enrollmentmethods
    }
    @Serializable data class Contact(val fullname: String)
}
@Serializable private data class EnrolMethod(val id: Int, val type: String)
@Serializable private data class SelfInfo(val id: Int, val enrolpassword: String? = null)   // solo viene si pide clave
@Serializable private data class EnrolResult(val status: Boolean, val warnings: List<W> = emptyList()) {
    @Serializable data class W(val message: String? = null)
}

/** true = inscrito. false = la materia pide clave y no se mandó. */
private suspend fun enrol(token: String, courseId: Int, key: String?): Boolean {
    val methods = TecTlajo.call<List<EnrolMethod>>(token, "core_enrol_get_course_enrolment_methods", listOf("courseid" to "$courseId"))
    val m = methods.firstOrNull { it.type == "self" }
        ?: throw ApiError("Esta materia no permite inscribirse desde la app. Pídele al maestro que te inscriba.")
    val info = TecTlajo.call<SelfInfo>(token, "enrol_self_get_instance_info", listOf("instanceid" to "${m.id}"))
    if (info.enrolpassword != null && key.isNullOrEmpty()) return false
    val params = listOf("courseid" to "$courseId", "instanceid" to "${m.id}") + (if (!key.isNullOrEmpty()) listOf("password" to key) else emptyList())
    val r = TecTlajo.call<EnrolResult>(token, "enrol_self_enrol_user", params)
    if (!r.status) throw ApiError(r.warnings.firstOrNull()?.message?.let(::plainText) ?: "TecTlajo no te inscribió. Revisa la clave.")
    return true
}

@Composable
fun CourseSearchScreen(store: Store, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FoundCourses.C>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<Int?>(null) }
    var askKey by remember { mutableStateOf<FoundCourses.C?>(null) }
    var key by remember { mutableStateOf("") }
    var done by remember { mutableStateOf<String?>(null) }

    fun search() {
        val q = query.trim()
        if (q.length < 2) return
        searching = true; error = null
        scope.launch {
            try {
                results = TecTlajo.call<FoundCourses>(token(ctx), "core_course_search_courses",
                    listOf("criterianame" to "search", "criteriavalue" to q, "page" to "0", "perpage" to "30")).courses
            } catch (e: Exception) { error = e.message }
            searching = false
        }
    }

    fun enrolIn(c: FoundCourses.C, withKey: String? = null) {
        busy = c.id; error = null
        scope.launch {
            try {
                if (!enrol(token(ctx), c.id, withKey)) { key = ""; askKey = c }
                else {
                    store.syncTecTlajo()
                    // Que salga en "Mis materias" aunque Moodle no la marque en curso.
                    store.tecCourses.firstOrNull { it.id == c.id }?.let { store.setInMyCourses(it, true) }
                    done = "Ya estás inscrito en ${TecTlajo.shortName(c.fullname)}. Aparece en Mis materias."
                }
            } catch (e: Exception) { error = e.message }
            busy = null
        }
    }

    val enrolled = store.tecCourses.map { it.id }.toSet()
    Screen("Inscribirme", onBack) {
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                              placeholder = { Text("Clave o nombre de la materia") },
                              leadingIcon = { Icon(Icons.Filled.Search, null) },
                              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                              keyboardActions = KeyboardActions(onSearch = { search() }))
        }
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        val r = results
        when {
            searching -> item { Loading() }
            r == null -> item {
                Text("Escribe la clave (por ejemplo SCC-1014) o el nombre de la materia.",
                     style = MaterialTheme.typography.bodyMedium, color = T.c.inkSoft)
            }
            r.isEmpty() -> item { Text("No encontré materias con «$query».", color = T.c.inkSoft) }
            else -> items(r, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(TecTlajo.shortName(c.fullname), fontWeight = FontWeight.SemiBold)
                        Text(listOfNotNull(c.categoryname, c.contacts.firstOrNull()?.fullname).filter { it.isNotBlank() }.joinToString(" · "),
                             style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft, maxLines = 2)
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        c.id in enrolled -> Icon(Icons.Filled.CheckCircle, "Ya estás inscrito", tint = T.c.primary)
                        busy == c.id -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        c.selfEnrol -> OutlinedButton(enabled = busy == null, onClick = { enrolIn(c) }) { Text("Inscribirme") }
                        else -> Text("Te inscribe\nel maestro", style = MaterialTheme.typography.labelSmall, color = T.c.inkSoft,
                                     textAlign = TextAlign.End)
                    }
                }
            }
        }
    }

    askKey?.let { c ->
        AlertDialog(
            onDismissRequest = { askKey = null },
            containerColor = T.c.card,
            title = { Text("Clave de inscripción") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Esta materia pide la clave que da el maestro.")
                    OutlinedTextField(key, { key = it }, singleLine = true, label = { Text("Clave") },
                                      visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(enabled = key.isNotEmpty(), onClick = { askKey = null; enrolIn(c, key) }) { Text("Inscribirme") } },
            dismissButton = { TextButton(onClick = { askKey = null }) { Text("Cancelar") } },
        )
    }
    done?.let { msg ->
        AlertDialog(onDismissRequest = { done = null }, containerColor = T.c.card, text = { Text(msg) },
                    confirmButton = { TextButton(onClick = { done = null }) { Text("OK") } })
    }
}

// MARK: Pantalla de la materia

@Composable
fun CourseScreen(store: Store, course: TecCourse, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    var sections by remember { mutableStateOf<List<CourseSection>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDone by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    // Pantallas dentro de la materia (cada una reemplaza a esta mientras está abierta).
    var openTask by remember { mutableStateOf<TaskItem?>(null) }
    var grades by remember { mutableStateOf(false) }
    var forum by remember { mutableStateOf<Module?>(null) }

    suspend fun load() {
        try { sections = TecTlajo.call(token(ctx), "core_course_get_contents", listOf("courseid" to "${course.id}")); error = null }
        catch (e: Exception) { error = e.message ?: "No se pudo cargar la materia" }
    }
    LaunchedEffect(reload) { load() }

    openTask?.let { AssignmentScreen(store, it) { openTask = null }; return }
    if (grades) { GradesScreen(store, course) { grades = false }; return }
    forum?.let { m -> ForumScreen(m.instance ?: 0, m.name, m.description) { forum = null }; return }

    val tasks = store.tasks.filter { it.courseId == course.id }.sortedBy { it.due }
    val pending = tasks.filter { !it.done }
    val done = tasks.filter { it.done }

    Screen("Materia", onBack, onRefresh = { load(); store.syncTecTlajo() }) {
        item {
            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(course.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (course.category.isNotEmpty()) Text(course.category, color = T.c.inkSoft)
                TextButton(onClick = { grades = true }) { Icon(Icons.Filled.Star, null); Text("  Calificaciones") }
            }
        }
        if (tasks.isNotEmpty()) item {
            Section("Trabajos") {
                (pending + if (showDone) done else emptyList()).forEach { t ->
                    TaskRow(t, null, Modifier.clickable { openTask = t }) {}
                }
                if (done.isNotEmpty()) TextButton(onClick = { showDone = !showDone }) {
                    Text(if (showDone) "Ocultar entregadas" else "Ver entregadas (${done.size})")
                }
            }
        }
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        val s = sections
        if (s == null) { if (error == null) item { Loading() } }
        else s.filter { it.modules.isNotEmpty() || plainText(it.summary.orEmpty()).isNotEmpty() || "<img" in it.summary.orEmpty() }.forEach { sec ->
            item(key = "s${sec.id}") {
                Section(sec.name) {
                    sec.summary?.takeIf { plainText(it).isNotEmpty() || "<img" in it }?.let { HtmlBlock(it, color = T.c.inkSoft) }
                    sec.modules.forEach { m ->
                        ModuleRow(m,
                            openAssign = {
                                openTask = tasks.firstOrNull { it.assignId == m.instance }
                                    ?: TaskItem(title = m.name, course = course.name, link = m.url, assignId = m.instance, courseId = course.id)
                            },
                            openForum = { forum = m },
                            openUrl = { uri.openUri(it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(m: Module, openAssign: () -> Unit, openForum: () -> Unit, openUrl: (String) -> Unit) {
    if (m.uservisible == false) {
        Column {
            ModuleLabel(m.name, Icons.Filled.Lock, null)
            m.availabilityinfo?.let { Text(plainText(it), style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft) }
        }
        return
    }
    when (m.modname) {
        // Texto que el maestro pone entre actividades.
        "label" -> HtmlBlock(m.description ?: m.name)
        "assign" -> ModuleLabel(m.name, Icons.Filled.Description, "Tarea", openAssign)
        "forum" -> ModuleLabel(m.name, Icons.Filled.Forum, "Foro", openForum)
        "resource", "folder" -> m.files.forEach { f -> FileRow(f, Icons.Filled.Description, if (m.modname == "resource") m.name else null) }
        "page" -> m.files.firstOrNull { it.filename.endsWith(".html") }?.let { FileRow(it, Icons.Filled.Description, m.name) }
            ?: LinkRow(m, Icons.Filled.Description, openUrl)
        // El contenido de un enlace es la dirección a la que lleva.
        "url" -> m.contents.firstOrNull()?.fileurl?.let { u -> ModuleLabel(m.name, Icons.Filled.Link, "Enlace") { openUrl(u) } }
            ?: LinkRow(m, Icons.Filled.Link, openUrl)
        // Exámenes, cuestionarios y demás actividades se hacen en la plataforma.
        else -> LinkRow(m, if (m.modname == "quiz") Icons.Filled.Checklist else Icons.Filled.GridView, openUrl)
    }
}

@Composable
private fun LinkRow(m: Module, icon: ImageVector, openUrl: (String) -> Unit) =
    m.url?.let { u -> ModuleLabel(m.name, icon, "Se abre en TecTlajo") { openUrl(u) } } ?: ModuleLabel(m.name, icon, null)

@Composable
private fun ModuleLabel(name: String, icon: ImageVector, kind: String?, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = T.c.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name)
            kind?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft) }
        }
    }
}

// MARK: Calificaciones

@Composable
private fun GradesScreen(store: Store, course: TecCourse, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<GradeItems.Item>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val uid = TecTlajo.userId(ctx)
        if (uid == null) { error = "Actualiza tus tareas para cargar tus calificaciones."; return@LaunchedEffect }
        try {
            val g = TecTlajo.call<GradeItems>(token(ctx), "gradereport_user_get_grade_items", listOf("courseid" to "${course.id}", "userid" to "$uid"))
            // Primero las actividades y al final el total.
            items = g.usergrades.firstOrNull()?.gradeitems.orEmpty().sortedBy { if (it.itemtype == "course") 1 else 0 }
        } catch (e: Exception) { error = e.message ?: "No se pudieron cargar las calificaciones" }
    }
    Screen("Calificaciones", onBack) {
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        val list = items
        if (list == null) { if (error == null) item { Loading() } }
        else {
            if (list.isEmpty()) item { Text("Todavía no hay calificaciones.", color = T.c.inkSoft) }
            items(list, key = { it.id }) { i ->
                val total = i.itemtype == "course"
                val grade = i.gradeformatted?.let(::plainText)?.takeIf { it.isNotEmpty() && it != "-" } ?: "—"
                Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (total) "Total del curso" else (i.itemname ?: "Actividad"), Modifier.weight(1f),
                         fontWeight = if (total) FontWeight.Bold else FontWeight.Normal)
                    Text(grade, fontWeight = FontWeight.SemiBold, color = if (total) T.c.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

// MARK: Foros

@Composable
private fun ForumScreen(forumId: Int, name: String, intro: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var discussions by remember { mutableStateOf<List<Discussions.D>?>(null) }
    var canAdd by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Discussions.D?>(null) }

    suspend fun load() {
        try {
            discussions = TecTlajo.call<Discussions>(token(ctx), "mod_forum_get_forum_discussions",
                listOf("forumid" to "$forumId", "page" to "0", "perpage" to "50")).discussions
            canAdd = runCatching { TecTlajo.call<CanAdd>(token(ctx), "mod_forum_can_add_discussion", listOf("forumid" to "$forumId")).status }.getOrDefault(false)
            error = null
        } catch (e: Exception) { error = e.message ?: "No se pudo cargar el foro" }
    }
    LaunchedEffect(Unit) { load() }

    open?.let { d -> DiscussionScreen(d.discussion, d.name) { open = null }; return }

    Screen("Foro", onBack, actions = {
        if (canAdd) IconButton(onClick = { writing = true }) { Icon(Icons.Filled.Edit, "Nuevo tema") }
    }, onRefresh = { load() }) {
        item {
            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                plainText(intro.orEmpty()).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = T.c.inkSoft) }
            }
        }
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        val list = discussions
        if (list == null) { if (error == null) item { Loading() } }
        else {
            item { SectionTitle("Temas") }
            if (list.isEmpty()) item { Text("Todavía no hay temas.", color = T.c.inkSoft) }
            items(list, key = { it.id }) { d ->
                Column(Modifier.fillMaxWidth().card { open = d }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (d.pinned == true) Icon(Icons.Filled.PushPin, "Fijado", tint = T.c.warn, modifier = Modifier.size(16.dp))
                        Text((if (d.pinned == true) " " else "") + d.name, fontWeight = FontWeight.SemiBold)
                    }
                    Text("${d.userfullname.orEmpty()} · ${whenText(d.created)}", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                    d.numreplies?.takeIf { it > 0 }?.let {
                        Text("$it respuesta${if (it == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                    }
                }
            }
        }
    }
    if (writing) PostComposer("Nuevo tema", askSubject = true, onClose = { writing = false }) { subject, text ->
        TecTlajo.call<NewDiscussion>(token(ctx), "mod_forum_add_discussion",
            listOf("forumid" to "$forumId", "subject" to subject, "message" to moodleHtml(text)))
        load()
    }
}

@Composable
private fun DiscussionScreen(discussionId: Int, name: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var posts by remember { mutableStateOf<List<Posts.P>?>(null) }
    var replyTo by remember { mutableStateOf<Posts.P?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        try {
            posts = TecTlajo.call<Posts>(token(ctx), "mod_forum_get_discussion_posts",
                listOf("discussionid" to "$discussionId", "sortby" to "created", "sortdirection" to "ASC")).posts
            error = null
        } catch (e: Exception) { error = e.message ?: "No se pudo cargar el tema" }
    }
    LaunchedEffect(Unit) { load() }

    Screen(name, onBack, actions = {
        posts?.firstOrNull()?.takeIf { it.capabilities?.reply != false }?.let { first ->
            IconButton(onClick = { replyTo = first }) { Icon(Icons.AutoMirrored.Filled.Reply, "Responder") }
        }
    }, onRefresh = { load() }) {
        error?.let { item { Detail(Icons.Filled.Warning, it) } }
        val list = posts
        if (list == null) { if (error == null) item { Loading() } }
        else items(list, key = { it.id }) { p ->
            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    Text(p.author?.fullname.orEmpty(), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(whenText(p.timecreated), style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
                p.parentid?.takeIf { it != 0 }?.let { pid -> list.firstOrNull { it.id == pid } }?.let { parent ->
                    Text("Respuesta a ${parent.author?.fullname.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
                Text(plainText(p.message))
                p.attachments.forEach { a -> FileRow(MFile(a.filename, a.url), Icons.Filled.AttachFile) }
                if (p.capabilities?.reply != false) TextButton(onClick = { replyTo = p }) {
                    Icon(Icons.AutoMirrored.Filled.Reply, null); Text("  Responder")
                }
            }
        }
    }
    replyTo?.let { p ->
        PostComposer("Responder a ${p.author?.fullname.orEmpty()}", askSubject = false, onClose = { replyTo = null }) { _, text ->
            TecTlajo.call<NewPost>(token(ctx), "mod_forum_add_discussion_post",
                listOf("postid" to "${p.id}", "subject" to "Re: $name", "message" to moodleHtml(text)))
            load()
        }
    }
}

/** Escribir un tema o una respuesta del foro. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PostComposer(title: String, askSubject: Boolean, onClose: () -> Unit, send: suspend (String, String) -> Unit) {
    var subject by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (askSubject) OutlinedTextField(subject, { subject = it }, label = { Text("Asunto") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(text, { text = it }, label = { Text("Escribe tu mensaje") }, minLines = 6, modifier = Modifier.fillMaxWidth())
            Text("Se publica en TecTlajo con tu nombre, igual que si lo escribieras en la página.",
                 style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
            error?.let { Text(it, color = T.c.danger) }
            Button(enabled = !busy && text.isNotBlank() && (!askSubject || subject.isNotBlank()), modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true; error = null
                scope.launch {
                    try { send(subject.trim(), text); onClose() } catch (e: Exception) { error = e.message ?: "No se pudo publicar" }
                    busy = false
                }
            }) { Text(if (busy) "Publicando…" else "Publicar") }
        }
    }
}

// MARK: Sección "TecTlajo" en Materias

/** Un curso de "Mis materias" con su punto de color y cuántas tareas tiene pendientes. */
@Composable
fun CourseRow(c: TecCourse, pending: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().card(onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(subjectColor(c.id), CircleShape))
        Spacer(Modifier.width(12.dp))
        Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (pending > 0) Text("$pending", color = onPencil, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                              modifier = Modifier.background(T.c.pencil, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
    }
}
