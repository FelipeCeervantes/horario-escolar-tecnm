package mx.tecnm.tlajomulco.horario

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * TecTlajo es el Moodle de la escuela. Se usa la misma API que la app oficial de Moodle (servicio
 * moodle_mobile_app, activado por la escuela): con usuario y contraseña se pide un token una sola vez,
 * el token se guarda en el teléfono y la contraseña no se guarda en ningún lado. Igual que en iOS.
 */
object TecTlajo {
    const val SITE = "https://ead.tlajomulco.tecnm.mx"

    @Serializable private data class SiteInfo(val userid: Int, val fullname: String = "", val username: String = "")
    @Serializable private data class TimelineCourses(val courses: List<C>) {
        @Serializable data class C(val id: Int, val fullname: String, val coursecategory: String? = null,
                                   val startdate: Long? = null, val enddate: Long? = null)
    }
    @Serializable private data class Assignments(val courses: List<C>) {
        @Serializable data class C(val id: Int, val fullname: String, val assignments: List<A>)
        @Serializable data class A(val id: Int, val cmid: Int, val name: String, val duedate: Long)
    }
    @Serializable private data class ActionEvents(val events: List<E>) {
        @Serializable data class E(val instance: Int? = null, val modulename: String? = null)
    }

    class Expired : Exception("Tu sesión de TecTlajo venció. Vuelve a conectarla.")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tectlajo", Context.MODE_PRIVATE)
    // El token va cifrado con el Keystore y descifrarlo es lento: se guarda en memoria junto con el valor cifrado
    // del que salió, así cada pantalla y cada llamada no lo descifran otra vez.
    @Volatile private var tokenCache: Pair<String, String?>? = null
    fun token(ctx: Context): String? {
        val raw = prefs(ctx).getString("token", null) ?: return null
        tokenCache?.let { if (it.first == raw) return it.second }
        return Secure.get(prefs(ctx), "token").also { tokenCache = raw to it }
    }
    fun user(ctx: Context): String? = prefs(ctx).getString("user", null)

    /** Nombre completo y usuario (en la escuela es el número de control), para llenar portadas. */
    fun profile(ctx: Context): Pair<String, String> =
        prefs(ctx).getString("nombre", "").orEmpty() to prefs(ctx).getString("usuario", "").orEmpty()

    /** Id del alumno en Moodle, para pedir sus calificaciones. */
    fun userId(ctx: Context): Int? = prefs(ctx).getInt("uid", 0).takeIf { it > 0 }

    /** Todos los cursos del alumno en TecTlajo (la plataforma también muestra los de semestres pasados). */
    fun courses(ctx: Context): List<TecCourse> =
        runCatching { json.decodeFromString<List<TecCourse>>(prefs(ctx).getString("cursos", "[]")!!) }.getOrDefault(emptyList())

    // Cursos que el alumno movió a mano: ocultos de "Mis materias" o agregados aunque Moodle no los marque en curso.
    private fun ids(ctx: Context, name: String) = prefs(ctx).getStringSet(name, emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    /** "Mis materias": las que están en curso, más las que el alumno agregó, menos las que ocultó. */
    fun myCourses(ctx: Context): List<TecCourse> {
        val hidden = ids(ctx, "ocultos"); val shown = ids(ctx, "mostrados")
        return courses(ctx).filter { (it.current || it.id in shown) && it.id !in hidden }
    }

    fun setInMyCourses(ctx: Context, c: TecCourse, on: Boolean) {
        val hidden = ids(ctx, "ocultos").toMutableSet(); val shown = ids(ctx, "mostrados").toMutableSet()
        if (on) { hidden -= c.id; if (!c.current) shown += c.id } else { shown -= c.id; hidden += c.id }
        prefs(ctx).edit().putStringSet("ocultos", hidden.map { "$it" }.toSet()).putStringSet("mostrados", shown.map { "$it" }.toSet()).apply()
    }

    /** Moodle responde con 200 aunque falle; el error viene en el JSON. */
    internal fun check(text: String): String {
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val msg = o?.let { (it["error"] ?: it["message"]) as? JsonPrimitive }?.contentOrNull
        val code = (o?.get("errorcode") as? JsonPrimitive)?.contentOrNull
        if (code == "invalidtoken") throw Expired()
        if (msg != null) throw ApiError(if (code == "invalidlogin") "Usuario o contraseña incorrectos" else msg)
        return text
    }

    internal suspend fun post(path: String, form: List<Pair<String, String>>): String = withContext(Dispatchers.IO) {
        val text = try {
            val c = (URL(SITE + path).openConnection() as HttpURLConnection).timeouts()
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { o -> o.write(form.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }.toByteArray()) }
            (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        } catch (e: IOException) {
            throw IOException(SIN_CONEXION, e)
        }
        check(text)
    }

    internal suspend inline fun <reified T> call(token: String, function: String, params: List<Pair<String, String>> = emptyList()): T =
        json.decodeFromString(post("/webservice/rest/server.php",
            listOf("wstoken" to token, "wsfunction" to function, "moodlewsrestformat" to "json") + params))

    suspend fun connect(ctx: Context, user: String, password: String) {
        val text = post("/login/token.php", listOf("username" to user, "password" to password, "service" to "moodle_mobile_app"))
        val token = (json.parseToJsonElement(text).jsonObject["token"] as? JsonPrimitive)?.contentOrNull ?: throw ApiError("TecTlajo no dio acceso")
        // La primera vez no se notifica todo lo que ya existía.
        prefs(ctx).edit().putString("user", user).remove("vistas").apply()
        Secure.put(prefs(ctx), "token", token)
        schedule(ctx)
    }

    fun disconnect(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    /** "SCC-1014 - Lenguajes de Interfaz - Agosto a Diciembre 2026" → "Lenguajes de Interfaz". */
    fun shortName(s: String): String {
        var n = s.replace(Regex("""^[A-Z]{3}-?\d{3,4}(-[A-Z0-9]+)*\s*-?\s*"""), "")
        n = n.replace(Regex("""\s*\([^)]*\)"""), "")
        n = n.substringBefore(" - ").trim()
        return n.ifEmpty { s }
    }

    /**
     * Baja las tareas de los cursos del alumno y regresa la lista de tareas con las de TecTlajo al día.
     * Las que no están entregadas salen pendientes; las nuevas desde la última vez se avisan con una notificación.
     */
    suspend fun sync(ctx: Context, current: List<TaskItem>): List<TaskItem> {
        val t = token(ctx) ?: return current
        try {
            // Las consultas que no dependen una de otra se piden a la vez.
            val (me, list) = coroutineScope {
                val a = async { call<SiteInfo>(t, "core_webservice_get_site_info") }
                val b = async {
                    call<TimelineCourses>(t, "core_course_get_enrolled_courses_by_timeline_classification",
                        listOf("classification" to "all", "limit" to "0", "offset" to "0", "sort" to "fullname"))
                }
                a.await() to b.await()
            }
            val now = System.currentTimeMillis() / 1000
            // "En curso" como lo calcula Moodle: ya empezó y no ha terminado (sin fecha de fin cuenta como en curso).
            val all = list.courses.map { c ->
                TecCourse(c.id, shortName(c.fullname), c.fullname, c.coursecategory.orEmpty(),
                          (c.startdate ?: 0) <= now && ((c.enddate ?: 0) == 0L || (c.enddate ?: 0) > now))
            }
            prefs(ctx).edit().putString("nombre", me.fullname).putString("usuario", me.username).putInt("uid", me.userid)
                .putString("cursos", json.encodeToString(all)).apply()
            if (all.isEmpty()) return current
            // Se piden las tareas de todos los cursos para no avisar de golpe al volver a mostrar uno oculto,
            // pero solo las de "Mis materias" salen en la lista.
            // Moodle solo pone "acción pendiente" a lo que falta entregar.
            val from = System.currentTimeMillis() / 1000 - 60 * 86400
            val (a, ev) = coroutineScope {
                val x = async { call<Assignments>(t, "mod_assign_get_assignments", all.mapIndexed { i, c -> "courseids[$i]" to "${c.id}" }) }
                val y = async { call<ActionEvents>(t, "core_calendar_get_action_events_by_timesort", listOf("timesortfrom" to "$from", "limitnum" to "50")) }
                x.await() to y.await()
            }
            val mine = myCourses(ctx).map { it.id }.toSet()
            val pending = ev.events.filter { it.modulename == "assign" }.mapNotNull { it.instance }.toSet()

            val recent = System.currentTimeMillis() - 30 * 86_400_000L
            val fresh = a.courses.filter { it.id in mine }.flatMap { c ->
                c.assignments.filter { it.duedate > 0 }.mapNotNull { x ->
                    val due = x.duedate * 1000
                    val open = x.id in pending
                    if (!open && due < recent) return@mapNotNull null   // lo viejo y entregado no estorba
                    val id = "tectlajo-${x.id}"
                    TaskItem(id = id, title = x.name, due = due, done = !open || current.any { it.id == id && it.done },
                             course = shortName(c.fullname), link = "$SITE/mod/assign/view.php?id=${x.cmid}",
                             assignId = x.id, courseId = c.id)
                }
            }

            val p = prefs(ctx)
            val seen = p.getStringSet("vistas", null)
            val ids = a.courses.flatMap { c -> c.assignments.map { it.id.toString() } }.toSet()
            if (seen != null) {
                val fmt = DateTimeFormatter.ofPattern("EEEE d, H:mm", es)
                for (c in a.courses) if (c.id in mine) for (x in c.assignments) if (x.id.toString() !in seen) {
                    val due = if (x.duedate > 0) " · entrega " + Instant.ofEpochSecond(x.duedate).atZone(ZoneId.systemDefault()).format(fmt) else ""
                    Notify.show(ctx, "tareas", "Nueva tarea · ${shortName(c.fullname)}", x.name + due, "tt${x.id}".hashCode())
                }
            }
            p.edit().putStringSet("vistas", ids + (seen ?: emptySet())).remove("error").apply()
            return current.filter { it.link == null } + fresh
        } catch (e: Expired) {
            disconnect(ctx)
            prefs(ctx).edit().putString("error", e.message).apply()
            return current.filter { it.link == null }
        }
    }

    fun error(ctx: Context): String? = prefs(ctx).getString("error", null)

    /** Revisa cada hora aproximadamente (Android junta las alarmas para ahorrar batería). */
    fun schedule(ctx: Context) {
        val pi = PendingIntent.getBroadcast(ctx, 7_000, Intent(ctx, TecTlajoReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (token(ctx) == null) { am.cancel(pi); return }
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HOUR,
                               AlarmManager.INTERVAL_HOUR, pi)
    }
}

/** Un curso de TecTlajo. `current` = en curso según sus fechas en Moodle. */
@Serializable
data class TecCourse(val id: Int, val name: String, val fullname: String, val category: String, val current: Boolean)

/** Revisión de TecTlajo con la app cerrada: actualiza las tareas guardadas y avisa de las nuevas. */
class TecTlajoReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val file = File(ctx.filesDir, "datos.json")
                val saved = runCatching { json.decodeFromString<Saved>(file.readText()) }.getOrNull() ?: Saved()
                val tasks = TecTlajo.sync(ctx, saved.tasks)
                writeAtomic(file, json.encodeToString(saved.copy(tasks = tasks)))
                Reminders.schedule(ctx)
            } catch (_: Exception) {
                // Sin internet o la plataforma caída: se intenta en la próxima revisión.
            } finally {
                done.finish()
            }
        }
    }
}
