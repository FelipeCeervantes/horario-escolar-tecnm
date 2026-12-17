package mx.tecnm.tlajomulco.horario

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Canales y forma de mostrar las notificaciones (recordatorios locales y push). */
object Notify {
    fun channels(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel("avisos", "Avisos de maestros", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Clase cancelada, retrasos, recesos y cambios de aula"
            },
            NotificationChannel("clases", "Recordatorios de clase", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "10 minutos antes de cada clase y la noche anterior"
            },
            NotificationChannel("tareas", "Tareas", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tareas nuevas del maestro y fechas de entrega"
            },
        ))
    }

    fun show(ctx: Context, channel: String, title: String, body: String, id: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                             PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}

/**
 * Recordatorios locales, igual que en iOS: 10 min antes de cada clase, "prepara tu mochila" a las 20:00
 * la noche anterior y cada tarea a su hora. Se programan con el próximo aviso de cada cosa; al sonar,
 * el receptor vuelve a llamar a schedule() y queda programada la siguiente semana.
 */
object Reminders {
    private const val PACK_MINUTES = 20 * 60

    @Synchronized   // se llama desde varios hilos (al guardar, al sonar un recordatorio, al revisar TecTlajo)
    fun schedule(ctx: Context) {
        val saved = runCatching { json.decodeFromString<Saved>(File(ctx.filesDir, "datos.json").readText()) }.getOrNull() ?: Saved()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val prefs = ctx.getSharedPreferences("alarmas", Context.MODE_PRIVATE)

        // ponytail: borra y recrea todas en cada cambio; sobra para decenas de clases y tareas.
        prefs.getStringSet("codigos", emptySet())!!.forEach { code ->
            PendingIntent.getBroadcast(ctx, code.toInt(), Intent(ctx, ReminderReceiver::class.java),
                                       PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { am.cancel(it); it.cancel() }
        }
        val codes = mutableSetOf<String>()
        fun at(time: ZonedDateTime, key: String, channel: String, title: String, body: String) {
            val code = key.hashCode()
            val intent = Intent(ctx, ReminderReceiver::class.java)
                .putExtra("canal", channel).putExtra("titulo", title).putExtra("texto", body).putExtra("id", code)
            val pi = PendingIntent.getBroadcast(ctx, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val ms = time.toInstant().toEpochMilli()
            // Exacta cuando el sistema lo permite; si no, Android la puede retrasar unos minutos.
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
            codes += code.toString()
        }

        val now = ZonedDateTime.now()
        val all = saved.classes + saved.subjects
        fun cancelled(subjectId: String, t: ZonedDateTime) =
            saved.notices.any { it.tipo == "sin_clase" && it.claseId == subjectId && it.fecha == t.toLocalDate().toString() }

        for (s in all) for (slot in s.slots) {
            // ponytail: clases antes de las 00:10 avisarían el mismo día en vez del anterior.
            var t = next(now, slot.day, slot.start - 10)
            if (cancelled(s.id, t)) t = t.plusWeeks(1)
            val room = slot.room ?: s.room
            at(t, "c${slot.id}", "clases", s.name, if (room.isEmpty()) "Empieza en 10 minutos" else "Empieza en 10 min · $room")
        }

        for (day in 1..7) {
            val tomorrow = day % 7 + 1
            val list = all.flatMap { s -> s.slots.filter { it.day == tomorrow }.map { s to it } }.sortedBy { it.second.start }
            if (list.isEmpty()) continue
            val lines = list.map { (s, sl) -> "${hm(sl.start)} ${s.name}" + ((sl.room ?: s.room).let { if (it.isEmpty()) "" else " ($it)" }) }
            val bring = list.map { it.first }.distinctBy { it.id }.mapNotNull { s -> s.bring?.takeIf { it.isNotBlank() }?.let { "${s.name}: $it" } }
            val body = (lines + if (bring.isEmpty()) emptyList() else listOf("Llevar → " + bring.joinToString(" · "))).joinToString("\n")
            at(next(now, day, PACK_MINUTES), "p$day", "clases",
               "Prepara tu mochila · mañana ${list.size} clase${if (list.size == 1) "" else "s"}", body)
        }

        for (t in saved.tasks) if (!t.done && t.due > System.currentTimeMillis()) {
            val subject = all.firstOrNull { it.id == t.subjectId }
            // Las de TecTlajo avisan un día antes (o una hora antes si ya falta menos), para alcanzar a entregarlas.
            val whenMs = if (t.link == null) t.due
                         else listOf(t.due - 86_400_000, t.due - 3_600_000).firstOrNull { it > System.currentTimeMillis() } ?: t.due
            val body = if (t.link == null) t.title else "${t.title} · entrega ${dueText(t.due)}"
            at(Instant.ofEpochMilli(whenMs).atZone(ZoneId.systemDefault()), "t${t.id}", "tareas",
               (subject?.name ?: t.course)?.let { "Pendiente · $it" } ?: "Pendiente", body)
        }
        prefs.edit().putStringSet("codigos", codes).apply()
    }

    /** La próxima vez que sea ese día (1 = lunes) a esa hora (minutos desde medianoche), después de ahora. */
    fun next(now: ZonedDateTime, day: Int, minuteOfDay: Int): ZonedDateTime {
        var t = now.toLocalDate().atStartOfDay(now.zone).plusMinutes(minuteOfDay.toLong())
        t = t.plusDays(((day - t.dayOfWeek.value + 7) % 7).toLong())
        return if (t.isAfter(now)) t else t.plusWeeks(1)
    }
}

/** Suena un recordatorio: lo muestra y programa el de la semana siguiente. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Notify.show(ctx, intent.getStringExtra("canal") ?: "clases", intent.getStringExtra("titulo") ?: "",
                    intent.getStringExtra("texto") ?: "", intent.getIntExtra("id", 0))
        Reminders.schedule(ctx)
    }
}

/** Al reiniciar el teléfono o actualizar la app, Android borra las alarmas: se vuelven a programar. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.schedule(ctx)
        TecTlajo.schedule(ctx)
    }
}
