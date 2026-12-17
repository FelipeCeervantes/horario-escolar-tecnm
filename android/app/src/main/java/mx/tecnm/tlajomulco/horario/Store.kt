package mx.tecnm.tlajomulco.horario

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

// Supabase > Project Settings > API. La "anon key" es pública: los permisos los pone la base (RLS).
const val SUPABASE_URL = "https://TU-PROYECTO.supabase.co"
const val SUPABASE_KEY = "TU-ANON-KEY"
const val SCHOOL_DOMAIN = "@tlajomulco.tecnm.mx"
const val MIN_PASSWORD = 8   // contraseñas nuevas; las cuentas que ya existen pueden tener 6

/** Correo institucional bien escrito: algo antes de la arroba y exactamente el dominio de la escuela. */
fun validEmail(mail: String) = Regex("^[a-z0-9._%+-]+" + Regex.escape(SCHOOL_DOMAIN) + "$").matches(mail)
// Página pública: aviso de privacidad, borrar cuenta y panel (carpeta web/ publicada en Netlify).
const val WEB_URL = "https://horario-escolar-tlajomulco.netlify.app"
const val PRIVACY_URL = "$WEB_URL/privacidad.html"
const val LIMITE_AVISOS = "Ya mandaste 5 avisos en la última hora (o ya no eres jefe de este grupo). Intenta más tarde."
val SCHOOL_TZ: ZoneId = ZoneId.of("America/Mexico_City")

val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

const val SIN_CONEXION = "Sin conexión. Revisa tu internet e intenta de nuevo."

/** Tiempos de espera: sin ellos, con mala señal una pantalla se podía quedar cargando para siempre. */
fun HttpURLConnection.timeouts(read: Int = 30_000) = apply { connectTimeout = 15_000; readTimeout = read }

/** Guardar y programar recordatorios va en un solo hilo aparte, en orden, para no trabar la pantalla. */
val diskQueue: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Escribe aparte y luego reemplaza: si la app se cierra a medias, el archivo anterior queda intacto. */
fun writeAtomic(file: File, text: String) {
    val tmp = File.createTempFile(file.name, ".tmp", file.parentFile)
    tmp.writeText(text)
    if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
}

// MARK: Modelos (día 1 = lunes ... 7 = domingo, horas en minutos desde medianoche)

@Serializable
data class Slot(val id: String = newId(), val day: Int, val start: Int, val end: Int, val room: String? = null)

@Serializable
data class Subject(
    val id: String = newId(),
    val name: String = "",
    val room: String = "",
    val color: Int = 0,
    val slots: List<Slot> = emptyList(),
    val bring: String? = null,
    val teacher: String? = null,     // clases de la escuela
    val group: String? = null,
)

@Serializable
data class TaskItem(
    val id: String = newId(),
    val title: String = "",
    val due: Long = System.currentTimeMillis() + 3_600_000,
    val done: Boolean = false,
    val subjectId: String? = null,
    val school: Boolean = false,     // la dejó el maestro (viene de Supabase)
    val course: String? = null,      // tareas de TecTlajo: nombre del curso
    val link: String? = null,        // tareas de TecTlajo: dónde abrirla en la plataforma
    val assignId: Int? = null,       // tareas de TecTlajo: id de la tarea y del curso en Moodle
    val courseId: Int? = null,
)

@Serializable
data class Saved(
    val subjects: List<Subject> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val classes: List<Subject> = emptyList(),   // copia para ver el horario sin internet
    val notices: List<Notice> = emptyList(),    // para no recordar una clase cancelada
    val changes: List<ClassChange> = emptyList(),   // cambios de horario de un día, para el horario sin internet
)

@Serializable
data class Profile(val nombre: String, val rol: String = "alumno", @SerialName("num_control") val numControl: String? = null)

@Serializable
data class Session(val access: String, val refresh: String, val expires: Long, val userId: String, val since: Long, val profile: Profile? = null)

fun newId() = UUID.randomUUID().toString()

// MARK: Lo que regresa la base

@Serializable data class Name(val nombre: String)
@Serializable data class RAula(val id: String, val nombre: String)
@Serializable data class RBloque(val id: String, val dia: Int, val inicio: String, val fin: String, val aula: Name? = null)

@Serializable
data class RClase(
    val id: String,
    val color: Int = 0,
    val materia: Name,
    val grupo: Name? = null,
    val maestro: Name? = null,
    val bloques: List<RBloque> = emptyList(),
) {
    fun subject() = Subject(
        id = id, name = materia.nombre, room = bloques.firstOrNull()?.aula?.nombre ?: "", color = color,
        slots = bloques.map { Slot(it.id, it.dia, clock(it.inicio), clock(it.fin), it.aula?.nombre) },
        teacher = maestro?.nombre, group = grupo?.nombre,
    )
}

@Serializable data class RGrupo(val nombre: String, val clases: List<RClase>)
@Serializable private data class Inscripcion(val clase: RClase)
@Serializable private data class RAlumno(val alumno: Profile)
@Serializable private data class RTarea(val id: String, @SerialName("clase_id") val claseId: String, val titulo: String, val entrega: String)
@Serializable private data class RAsistencia(@SerialName("bloque_id") val bloqueId: String, val escaneado: String)
@Serializable private data class RMarca(@SerialName("bloque_id") val bloqueId: String, val marcado: String)

/** Lo que ve el maestro al escanear el QR. */
data class ScanResult(val ok: Boolean, val title: String, val detail: String)

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val access: String,
    @SerialName("refresh_token") val refresh: String,
    @SerialName("expires_in") val expiresIn: Long,
    val user: User,
) {
    @Serializable data class User(val id: String)
}

@Serializable
data class Notice(
    val id: String,
    @SerialName("clase_id") val claseId: String,
    val tipo: String,
    val fecha: String,               // "2026-10-20"
    val minutos: Int? = null,
    val texto: String? = null,
    val aula: Name? = null,
) {
    val text: String
        get() {
            val main = when (tipo) {
                "sin_clase" -> "No habrá clase"
                "tarde" -> "El maestro llega ${minutos ?: 0} min tarde"
                "receso" -> "Receso de ${minutos ?: 0} min"
                "cambio_aula" -> "Cambio de aula" + (aula?.let { " → ${it.nombre}" } ?: "")
                else -> texto ?: ""
            }
            return if (tipo == "mensaje" || texto.isNullOrEmpty()) main else "$main · $texto"
        }
}

const val CLASE = "id,color,materia:materias(nombre),grupo:grupos(nombre),maestro:perfiles!maestro_id(nombre),bloques(id,dia,inicio,fin,aula:aulas(nombre))"

/** "08:30:00" → 510 */
fun clock(s: String): Int = s.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
fun hm(m: Int) = "%d:%02d".format(m / 60, m % 60)
fun today(): String = LocalDate.now(SCHOOL_TZ).toString()
fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

/** El QR trae horarioescolar://asistencia?t=TOKEN; si alguien imprimió solo el token, también sirve. */
fun qrToken(s: String): String = runCatching { Uri.parse(s).getQueryParameter("t") }.getOrNull() ?: s

class ApiError(message: String) : Exception(message)

private val translations = mapOf(
    "Invalid login credentials" to "Correo o contraseña incorrectos",
    "Email not confirmed" to "Primero confirma tu correo (revisa tu bandeja)",
    "User already registered" to "Ese correo ya tiene cuenta",
)

// MARK: Estado de la app

class Store(app: Application) : AndroidViewModel(app) {
    private val file = File(app.filesDir, "datos.json")
    private val prefs = app.getSharedPreferences("sesion", Context.MODE_PRIVATE)
    private val refreshLock = Mutex()

    var subjects by mutableStateOf(listOf<Subject>()); private set   // materias propias del alumno
    var classes by mutableStateOf(listOf<Subject>()); private set    // clases de la escuela
    var tasks by mutableStateOf(listOf<TaskItem>()); private set
    var notices by mutableStateOf(listOf<Notice>()); private set
    var changes by mutableStateOf(listOf<ClassChange>()); private set   // clases que un día se dan en otro horario
    var groupPosts by mutableStateOf(listOf<GroupPost>()); private set  // avisos y votaciones del jefe de grupo
    var myVotes by mutableStateOf(mapOf<String, Int>()); private set     // votación → opción que elegí
    var leaderGroups by mutableStateOf(listOf<LeaderGroup>()); private set   // grupos donde soy jefe
    var session by mutableStateOf<Session?>(null); private set
    var syncError by mutableStateOf<String?>(null); private set
    var alert by mutableStateOf<String?>(null)
    var arrivals by mutableStateOf(mapOf<String, Long>()); private set   // hoy: bloque → hora en que llegó el maestro
    var myMarks by mutableStateOf(mapOf<String, Long>()); private set    // alumno, hoy: bloque → hora en que marcó su asistencia
    var toast by mutableStateOf<String?>(null)                           // microaviso arriba
    var scanResult by mutableStateOf<ScanResult?>(null)
    private var arrivalsLoaded = false

    /** Todo lo que sale en el horario: lo de la escuela y lo propio. */
    val all get() = classes + subjects
    val isTeacher get() = session?.profile?.rol == "maestro"
    private val uid get() = session?.userId ?: ""

    init {
        runCatching { json.decodeFromString<Saved>(file.readText()) }.getOrNull()?.let {
            subjects = it.subjects; tasks = it.tasks; classes = it.classes; notices = it.notices; changes = it.changes
        }
        // La sesión va cifrada con una llave del Keystore (ver Secure).
        session = Secure.get(prefs, "s")?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }
    }

    /** Guarda en el teléfono y vuelve a programar los recordatorios con los datos nuevos. */
    private fun save() {
        val text = json.encodeToString(Saved(subjects, tasks, classes, notices, changes))
        val app = getApplication<Application>()
        diskQueue.execute { runCatching { writeAtomic(file, text); Reminders.schedule(app) } }
    }

    private fun storeSession(s: Session?) {
        session = s
        Secure.put(prefs, "s", s?.let { json.encodeToString(it) })
    }

    /** Corre algo en segundo plano y muestra el error si falla. */
    fun launch(block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() } catch (e: Exception) { alert = e.message ?: "Algo salió mal" }
        }
    }

    fun subject(id: String?) = all.firstOrNull { it.id == id }
    fun subjectOfSlot(id: String) = all.firstOrNull { s -> s.slots.any { it.id == id } }

    /** El aviso de "no habrá clase" para esa materia en esa fecha, si lo hay. */
    fun cancellation(subjectId: String, date: LocalDate) =
        notices.firstOrNull { it.tipo == "sin_clase" && it.claseId == subjectId && it.fecha == date.toString() }
    fun isSchool(s: Subject) = classes.any { it.id == s.id }

    fun upsert(s: Subject) {
        subjects = if (subjects.any { it.id == s.id }) subjects.map { if (it.id == s.id) s else it } else subjects + s
        save()
    }

    fun deleteSubject(id: String) {
        subjects = subjects.filter { it.id != id }
        tasks = tasks.map { if (it.subjectId == id) it.copy(subjectId = null) else it }
        save()
    }

    fun upsert(t: TaskItem) {
        tasks = if (tasks.any { it.id == t.id }) tasks.map { if (it.id == t.id) t else it } else tasks + t
        save()
    }

    fun deleteTask(id: String) {
        tasks = tasks.filter { it.id != id }
        save()
    }

    // MARK: TecTlajo

    var tecUser by mutableStateOf(TecTlajo.user(app)); private set
    var tecError by mutableStateOf(TecTlajo.error(app)); private set
    var tecCourses by mutableStateOf(TecTlajo.courses(app)); private set   // todos, también de otros semestres
    var myCourses by mutableStateOf(TecTlajo.myCourses(app)); private set  // "Mis materias"

    /** Mete o saca un curso de "Mis materias" y vuelve a bajar las tareas. */
    fun setInMyCourses(c: TecCourse, on: Boolean) {
        TecTlajo.setInMyCourses(getApplication(), c, on)
        myCourses = TecTlajo.myCourses(getApplication())
        launch { syncTecTlajo() }
    }

    suspend fun connectTecTlajo(user: String, password: String) {
        TecTlajo.connect(getApplication(), user, password)
        tecUser = user
        syncTecTlajo()
    }

    fun disconnectTecTlajo() {
        TecTlajo.disconnect(getApplication())
        TecTlajo.schedule(getApplication())
        tecUser = null
        tecCourses = emptyList()
        myCourses = emptyList()
        tasks = tasks.filter { it.link == null }
        save()
    }

    suspend fun syncTecTlajo() {
        if (tecUser == null) return
        try {
            tasks = TecTlajo.sync(getApplication(), tasks)
            tecError = TecTlajo.error(getApplication())
            tecUser = TecTlajo.user(getApplication())
            tecCourses = TecTlajo.courses(getApplication())
            myCourses = TecTlajo.myCourses(getApplication())
            save()
        } catch (e: Exception) {
            tecError = e.message ?: "No se pudo actualizar TecTlajo"
        }
    }

    // MARK: HTTP

    private suspend fun call(path: String, method: String = "GET", body: JsonElement? = null,
                             prefer: String? = null, auth: Boolean = true): String {
        val token = if (auth) accessToken() else null
        return withContext(Dispatchers.IO) {
            val (code, text) = try {
                val c = (URL("$SUPABASE_URL/$path").openConnection() as HttpURLConnection).timeouts()
                c.requestMethod = method
                c.setRequestProperty("apikey", SUPABASE_KEY)
                c.setRequestProperty("Content-Type", "application/json")
                prefer?.let { c.setRequestProperty("Prefer", it) }
                token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
                body?.let { b -> c.doOutput = true; c.outputStream.use { it.write(b.toString().toByteArray()) } }
                val status = c.responseCode
                status to (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (e: IOException) {
                throw IOException(SIN_CONEXION, e)   // sigue siendo IOException: sin internet no se cierra la sesión
            }
            if (code !in 200..299) throw ApiError(errorText(text, code))
            text
        }
    }

    private fun errorText(text: String, code: Int): String {
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val msg = listOf("message", "msg", "error_description", "error")
            .firstNotNullOfOrNull { (o?.get(it) as? JsonPrimitive)?.contentOrNull }
        return msg?.let { translations[it] ?: it } ?: "Error del servidor ($code)"
    }

    private suspend inline fun <reified T> get(path: String): T = json.decodeFromString(call(path))

    // Para las pantallas de cambios de clase (ScheduleChanges.kt): las funciones de la base y consultas sueltas.
    suspend fun rpcText(name: String, body: JsonElement): String = call("rest/v1/rpc/$name", "POST", body)
    suspend fun getText(path: String): String = call(path)
    val userId get() = uid

    private suspend fun accessToken(): String = refreshLock.withLock {
        val s = session ?: throw ApiError("Inicia sesión")
        if (s.expires > System.currentTimeMillis() + 60_000) return@withLock s.access
        val text = try {
            call("auth/v1/token?grant_type=refresh_token", "POST", buildJsonObject { put("refresh_token", s.refresh) }, auth = false)
        } catch (e: ApiError) {
            signOut()   // sin internet es IOException y la sesión se queda
            throw e
        }
        val t = json.decodeFromString<TokenResponse>(text)
        val renewed = s.copy(access = t.access, refresh = t.refresh, expires = System.currentTimeMillis() + t.expiresIn * 1000)
        storeSession(renewed)
        renewed.access
    }

    // MARK: Sesión

    suspend fun signIn(email: String, password: String) = start(
        call("auth/v1/token?grant_type=password", "POST",
             buildJsonObject { put("email", email); put("password", password) }, auth = false))

    /** Regresa false si Supabase pide confirmar el correo antes de entrar. */
    suspend fun signUp(email: String, password: String, name: String, control: String): Boolean {
        val text = call("auth/v1/signup", "POST", buildJsonObject {
            put("email", email)
            put("password", password)
            putJsonObject("data") {
                put("nombre", name)
                if (control.isNotBlank()) put("num_control", control)
            }
        }, auth = false)
        if (runCatching { json.decodeFromString<TokenResponse>(text) }.isFailure) return false
        start(text)
        return true
    }

    suspend fun resetPassword(email: String) {
        call("auth/v1/recover", "POST", buildJsonObject { put("email", email) }, auth = false)
    }

    private suspend fun start(text: String) {
        val t = json.decodeFromString<TokenResponse>(text)
        val now = System.currentTimeMillis()
        storeSession(Session(t.access, t.refresh, now + t.expiresIn * 1000, t.user.id, now))
        sync()
    }

    fun signOut() {
        val pushToken = prefs.getString("push", null)?.substringAfter(":")
        prefs.edit().remove("push").apply()
        session?.let { s ->
            viewModelScope.launch(Dispatchers.IO) {
                // Este teléfono deja de recibir los avisos de esa cuenta.
                if (pushToken != null) runCatching {
                    val c = (URL("$SUPABASE_URL/rest/v1/push_tokens?token=eq.${enc(pushToken)}").openConnection() as HttpURLConnection).timeouts()
                    c.requestMethod = "DELETE"
                    c.setRequestProperty("apikey", SUPABASE_KEY)
                    c.setRequestProperty("Authorization", "Bearer ${s.access}")
                    c.responseCode
                }
                runCatching {
                    val c = (URL("$SUPABASE_URL/auth/v1/logout?scope=local").openConnection() as HttpURLConnection).timeouts()
                    c.requestMethod = "POST"
                    c.setRequestProperty("apikey", SUPABASE_KEY)
                    c.setRequestProperty("Authorization", "Bearer ${s.access}")
                    c.responseCode
                }
            }
        }
        storeSession(null)
        classes = emptyList()
        notices = emptyList()
        groupPosts = emptyList()
        myVotes = emptyMap()
        leaderGroups = emptyList()
        arrivals = emptyMap()
        myMarks = emptyMap()
        arrivalsLoaded = false
        tasks = tasks.filter { !it.school }
        save()
    }

    /** Borra la cuenta en Supabase y todo lo de esa cuenta en este teléfono (lo exige Google Play). */
    suspend fun deleteAccount() {
        call("rest/v1/rpc/borrar_mi_cuenta", "POST", buildJsonObject {})
        signOut()
        subjects = emptyList()
        tasks = emptyList()
        save()
        prefs.edit().clear().apply()
        toast = "Tu cuenta se eliminó"
    }

    // MARK: Datos

    private var resumeJob: Job? = null

    /** Al volver a la app. Si ya hay una sincronización en curso (p. ej. al cerrar el permiso de notificaciones) no empieza otra. */
    fun syncOnResume() {
        if (resumeJob?.isActive == true) return
        resumeJob = viewModelScope.launch {
            try { sync(); syncTecTlajo() } catch (e: Exception) { alert = e.message ?: "Algo salió mal" }
        }
    }

    /** Baja perfil, clases, avisos y tareas del maestro. Sin internet se queda lo guardado. */
    suspend fun sync() {
        val s = session ?: return
        if (s.since < System.currentTimeMillis() - 30L * 86_400_000) { signOut(); return }
        try {
            val profile = get<List<Profile>>("rest/v1/perfiles?id=eq.$uid&select=nombre,rol,num_control").firstOrNull()
            session?.let { storeSession(it.copy(profile = profile)) }

            classes = if (isTeacher) {
                get<List<RClase>>("rest/v1/clases?maestro_id=eq.$uid&select=$CLASE").map { it.subject() }
            } else {
                get<List<Inscripcion>>("rest/v1/inscripciones?alumno_id=eq.$uid&select=clase:clases($CLASE)").map { it.clase.subject() }
            }
            // Lo demás no depende entre sí: se pide todo a la vez y la sincronización tarda la mitad.
            // Cambios de las últimas semanas y las próximas, para armar el horario de cada día.
            val desde = LocalDate.now(SCHOOL_TZ).minusDays(7)
            val since = enc(OffsetDateTime.now().minusDays(30).toString())
            coroutineScope {
                val hoy = async { loadToday() }
                val cambios = async {
                    get<List<ClassChange>>("rest/v1/cambios_clase?or=(fecha.gte.$desde,nueva_fecha.gte.$desde)" +
                                           "&select=id,bloque_id,fecha,nueva_fecha,inicio,fin,motivo,aula:aulas(nombre)")
                }
                val tareas = async { get<List<RTarea>>("rest/v1/tareas_clase?entrega=gte.$since&select=id,clase_id,titulo,entrega") }
                val grupo = async { runCatching { loadGroupPosts() } }
                hoy.await()
                changes = cambios.await()
                mergeSchoolTasks(tareas.await())
                grupo.await()
            }
            save()
            syncError = null
        } catch (e: Exception) {
            syncError = e.message ?: "Sin conexión"
        }
        runCatching { registerPush() }   // si falla (sin internet, sin Firebase) se intenta en la próxima sincronización
    }

    /** Registra este teléfono en Supabase para recibir los avisos push (solo si Firebase está configurado). */
    private suspend fun registerPush() {
        val token = Push.token(getApplication()) ?: return
        if (prefs.getString("push", null) == "$uid:$token") return
        // Queda a nombre de esta cuenta aunque el teléfono antes fuera de otra (alumno y maestro en el mismo).
        call("rest/v1/rpc/registrar_push", "POST", buildJsonObject { put("p_token", token); put("p_plataforma", "android") })
        prefs.edit().putString("push", "$uid:$token").apply()
    }

    /** Las tareas del maestro se mezclan con las propias; lo de "hecha" se queda en el teléfono. */
    private fun mergeSchoolTasks(remote: List<RTarea>) {
        val old = tasks.filter { it.school }.associateBy { it.id }
        tasks = tasks.filter { !it.school } + remote.map { r ->
            TaskItem(r.id, r.titulo, OffsetDateTime.parse(r.entrega).toInstant().toEpochMilli(),
                     old[r.id]?.done ?: false, r.claseId, school = true)
        }
    }

    fun toggleDone(t: TaskItem) = upsert(t.copy(done = !t.done))

    // MARK: Alumno

    suspend fun group(code: String): RGrupo? =
        get<List<RGrupo>>("rest/v1/grupos?codigo=eq.${enc(code)}&select=nombre,clases($CLASE)").firstOrNull()

    suspend fun enroll(ids: Collection<String>) {
        call("rest/v1/inscripciones", "POST", buildJsonArray {
            ids.forEach { add(buildJsonObject { put("alumno_id", uid); put("clase_id", it) }) }
        }, prefer = "resolution=ignore-duplicates")
        sync()
    }

    suspend fun drop(id: String) {
        call("rest/v1/inscripciones?alumno_id=eq.$uid&clase_id=eq.$id", "DELETE")
        classes = classes.filter { it.id != id }
        tasks = tasks.filter { !(it.school && it.subjectId == id) }
        save()
    }

    // MARK: Maestro

    /** El QR del aula: el maestro registra su llegada y el alumno, su asistencia (supabase/11_asistencia_alumnos.sql). */
    fun markAttendance(token: String) {
        if (!isTeacher) { markMyAttendance(token); return }
        viewModelScope.launch {
            scanResult = try {
                val text = call("rest/v1/rpc/marcar_asistencia", "POST", buildJsonObject { put("p_token", token) })
                // La función regresa un registro; según la versión de PostgREST llega como objeto o como lista de uno.
                val r = runCatching { json.decodeFromString<RAsistencia>(text) }.getOrNull()
                    ?: json.decodeFromString<List<RAsistencia>>(text).firstOrNull()
                val at = r?.let { OffsetDateTime.parse(it.escaneado).toInstant().toEpochMilli() } ?: System.currentTimeMillis()
                r?.let { arrivals = arrivals + (it.bloqueId to at) }
                val s = r?.let { subjectOfSlot(it.bloqueId) }
                val hora = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                ScanResult(true, "Entrada registrada",
                           (s?.let { it.name + (it.group?.let { g -> " · $g" } ?: "") + "\n" } ?: "") + "a las ${hm(hora.hour * 60 + hora.minute)}")
            } catch (e: Exception) {
                ScanResult(false, "No se pudo registrar", e.message ?: "Algo salió mal")
            }
        }
    }

    private fun markMyAttendance(token: String) {
        viewModelScope.launch {
            scanResult = try {
                val text = call("rest/v1/rpc/marcar_asistencia_alumno", "POST", buildJsonObject { put("p_token", token) })
                val r = runCatching { json.decodeFromString<RMarca>(text) }.getOrNull()
                    ?: json.decodeFromString<List<RMarca>>(text).firstOrNull()
                val at = r?.let { OffsetDateTime.parse(it.marcado).toInstant().toEpochMilli() } ?: System.currentTimeMillis()
                r?.let { myMarks = myMarks + (it.bloqueId to at) }
                val s = r?.let { subjectOfSlot(it.bloqueId) }
                val hora = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                ScanResult(true, "Asistencia registrada", (s?.let { it.name + "\n" } ?: "") + "a las ${hm(hora.hour * 60 + hora.minute)}")
            } catch (e: Exception) {
                ScanResult(false, "No se pudo registrar", e.message ?: "Algo salió mal")
            }
        }
    }

    /** Avisos próximos y llegadas del maestro de hoy (ligero: dos consultas; el alumno, una más con su asistencia). */
    private suspend fun loadToday() {
        val n = get<List<Notice>>("rest/v1/avisos?fecha=gte.${today()}&select=id,clase_id,tipo,fecha,minutos,texto,aula:aulas(nombre)&order=fecha,creado")
        val a = get<List<RAsistencia>>("rest/v1/asistencias?fecha=eq.${today()}&select=bloque_id,escaneado")
        val fresh = a.associate { it.bloqueId to OffsetDateTime.parse(it.escaneado).toInstant().toEpochMilli() }
        // Si la tabla todavía no existe en la base (antes de correr 11_asistencia_alumnos.sql) no pasa nada.
        if (!isTeacher) runCatching {
            myMarks = get<List<RMarca>>("rest/v1/asistencia_alumnos?fecha=eq.${today()}&select=bloque_id,marcado")
                .associate { it.bloqueId to OffsetDateTime.parse(it.marcado).toInstant().toEpochMilli() }
        }
        // Microaviso al alumno cuando el maestro acaba de llegar (no al abrir la app por primera vez).
        if (arrivalsLoaded && !isTeacher) {
            fresh.keys.firstOrNull { it !in arrivals }?.let { id -> subjectOfSlot(id)?.let { showToast("El maestro de ${it.name} ya llegó") } }
        }
        notices = n
        arrivals = fresh
        arrivalsLoaded = true
    }

    /** Se llama cada minuto con la app abierta. */
    suspend fun refreshToday() {
        if (session == null) return
        val before = notices
        runCatching { loadToday() }
        if (notices != before) save()
    }

    fun showToast(text: String) {
        toast = text
        viewModelScope.launch {
            kotlinx.coroutines.delay(4000)
            if (toast == text) toast = null
        }
    }

    suspend fun sendNotice(tipo: String, to: Collection<String>, date: LocalDate, minutes: Int?, room: String?, text: String) {
        call("rest/v1/avisos", "POST", buildJsonArray {
            to.forEach { id ->
                add(buildJsonObject {
                    put("clase_id", id); put("maestro_id", uid); put("tipo", tipo); put("fecha", date.toString())
                    minutes?.let { put("minutos", it) }
                    room?.let { put("aula_id", it) }
                    if (text.isNotBlank()) put("texto", text)
                })
            }
        })
        sync()
    }

    // MARK: Jefe de grupo (supabase/10_jefes_grupo.sql)

    /** Avisos de los últimos 3 días y votaciones abiertas de mis grupos; mis votos; los grupos donde soy jefe. */
    suspend fun loadGroupPosts() {
        // Primero, si soy jefe: no debe depender de que carguen los avisos (antes un error ahí escondía "Avisar a mi grupo").
        if (!isTeacher) runCatching { leaderGroups = json.decodeFromString(rpcText("mis_grupos_jefe", buildJsonObject {})) }
        val since = enc(OffsetDateTime.now().minusDays(14).toString())
        // perfiles!autor_id: avisos_grupo también llega a perfiles por votos, y sin decir cuál PostgREST responde PGRST201.
        val p = get<List<GroupPost>>("rest/v1/avisos_grupo?creado=gte.$since&select=id,grupo_id,autor_id,texto,opciones,cierra,creado," +
                                     "grupo:grupos(nombre),autor:perfiles!autor_id(nombre)&order=creado.desc&limit=30")
        val recent = OffsetDateTime.now().minusDays(3)
        groupPosts = p.filter { it.created.isAfter(recent) || (it.isPoll && it.isOpen) }
        myVotes = get<List<MyVote>>("rest/v1/votos?select=aviso_id,opcion").associate { it.avisoId to it.opcion }
    }

    suspend fun vote(post: GroupPost, option: Int) {
        rpcText("votar", buildJsonObject { put("p_aviso", post.id); put("p_opcion", option) })
        myVotes = myVotes + (post.id to option)
    }

    suspend fun voteCounts(post: GroupPost): Map<Int, Int> =
        json.decodeFromString<List<VoteCount>>(rpcText("resultados", buildJsonObject { put("p_aviso", post.id) })).associate { it.opcion to it.votos }

    suspend fun postToGroup(group: String, text: String, options: List<String>?, closes: OffsetDateTime?) {
        try {
            call("rest/v1/avisos_grupo", "POST", buildJsonObject {
                put("grupo_id", group); put("autor_id", uid); put("texto", text)
                options?.let { o -> put("opciones", buildJsonArray { o.forEach { add(JsonPrimitive(it)) } }) }
                closes?.let { put("cierra", it.toString()) }
            }, prefer = "return=minimal")
        } catch (e: Exception) {
            // La base rechaza si ya mandó 5 en la última hora (o si el admin le quitó lo de jefe).
            if ("row-level security" in (e.message ?: "")) throw Exception(LIMITE_AVISOS) else throw e
        }
        loadGroupPosts()
    }

    suspend fun deleteGroupPost(id: String) {
        call("rest/v1/avisos_grupo?id=eq.$id", "DELETE")
        groupPosts = groupPosts.filter { it.id != id }
    }

    suspend fun deleteNotice(id: String) {
        call("rest/v1/avisos?id=eq.$id", "DELETE")
        notices = notices.filter { it.id != id }
    }

    suspend fun sendHomework(title: String, due: Long, to: Collection<String>) {
        val entrega = java.time.Instant.ofEpochMilli(due).toString()
        call("rest/v1/tareas_clase", "POST", buildJsonArray {
            to.forEach { id -> add(buildJsonObject { put("clase_id", id); put("titulo", title); put("entrega", entrega) }) }
        })
        sync()
    }

    suspend fun deleteHomework(id: String) {
        call("rest/v1/tareas_clase?id=eq.$id", "DELETE")
        deleteTask(id)
    }

    suspend fun rooms(): List<RAula> = get("rest/v1/aulas?select=id,nombre&order=nombre")

    suspend fun students(classId: String): List<Profile> =
        get<List<RAlumno>>("rest/v1/inscripciones?clase_id=eq.$classId&select=alumno:perfiles(nombre,rol,num_control)")
            .map { it.alumno }.sortedBy { it.nombre }
}
