package mx.tecnm.tlajomulco.horario

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Avisos push con Firebase Cloud Messaging. Sin google-services.json la app funciona igual, solo sin push. */
object Push {
    suspend fun token(ctx: Context): String? {
        if (FirebaseApp.getApps(ctx).isEmpty()) return null
        return suspendCancellableCoroutine { c ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener { t -> c.resume(if (t.isSuccessful) t.result else null) }
        }
    }
}

class HorarioMessaging : FirebaseMessagingService() {
    // Con la app cerrada Android muestra el push solo; con la app abierta llega aquí y lo mostramos igual.
    override fun onMessageReceived(m: RemoteMessage) {
        val n = m.notification ?: return
        Notify.show(this, m.data["canal"] ?: "avisos", n.title ?: "Aviso", n.body ?: "", (m.messageId ?: n.body).hashCode())
    }

    // Firebase cambió el token del teléfono: se vuelve a registrar en Supabase en la próxima sincronización.
    override fun onNewToken(token: String) {
        getSharedPreferences("sesion", MODE_PRIVATE).edit().remove("push").apply()
    }
}
