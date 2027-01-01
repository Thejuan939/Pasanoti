package com.example.notirelay.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.example.notirelay.core.RelayManager

/**
 * Recibe, en el lado RECEPTOR, los taps sobre los botones de acción de las
 * notificaciones espejo. Cada botón lleva un PendingIntent que apunta aquí con
 * la clave de la notificación del emisor y el índice de la acción.
 *
 * Si la acción admite respuesta con texto, el texto escrito por el usuario llega
 * en el RemoteInput y se reenvía al emisor para que responda en su sistema.
 */
class ActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RELAY) return

        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val index = intent.getIntExtra(EXTRA_INDEX, -1)
        if (index < 0) return

        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_REPLY)?.toString()

        RelayManager.sendAction(key, index, replyText)

        // Cerrar la notificación espejo tras actuar sobre ella.
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        if (notifId != -1) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }
    }

    companion object {
        const val ACTION_RELAY = "com.example.notirelay.ACTION_RELAY"
        const val EXTRA_KEY = "extra_key"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
        const val KEY_REPLY = "key_reply_text"
    }
}
