package com.example.notirelay.core

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.RemoteInput
import com.example.notirelay.model.Envelope

/**
 * Ejecuta, en el lado EMISOR, una acción pedida por el receptor.
 *
 * Localiza la notificación activa por su clave, toma la acción por índice y
 * dispara su PendingIntent. Si la acción admite respuesta con texto
 * (RemoteInput) y el receptor envió [Envelope.Action.replyText], inyecta ese
 * texto en el intent antes de dispararlo (p. ej. responder un WhatsApp).
 */
object ActionExecutor {

    private const val TAG = "ActionExecutor"

    fun execute(context: Context, action: Envelope.Action) {
        val sbn = ActiveNotifications.get(action.key)
        if (sbn == null) {
            Log.w(TAG, "No hay notificación activa para la clave ${action.key}")
            return
        }
        val actions = sbn.notification?.actions
        if (actions == null || action.index !in actions.indices) {
            Log.w(TAG, "Índice de acción inválido: ${action.index}")
            return
        }

        val notifAction: Notification.Action = actions[action.index]
        val pending: PendingIntent = notifAction.actionIntent ?: run {
            Log.w(TAG, "La acción no tiene PendingIntent")
            return
        }

        val remoteInputs = notifAction.remoteInputs
        val hasRemoteInput = !remoteInputs.isNullOrEmpty()

        try {
            if (hasRemoteInput && action.replyText != null) {
                // Inyectar el texto de respuesta en el RemoteInput.
                val fillIn = Intent()
                val results = Bundle()
                remoteInputs!!.forEach { ri ->
                    results.putCharSequence(ri.resultKey, action.replyText)
                }
                // Convertir los RemoteInput de android.app a androidx para rellenar.
                val androidxInputs = remoteInputs.map { ri ->
                    RemoteInput.Builder(ri.resultKey)
                        .setLabel(ri.label)
                        .build()
                }.toTypedArray()
                RemoteInput.addResultsToIntent(androidxInputs, fillIn, results)
                pending.send(context, 0, fillIn)
            } else {
                pending.send()
            }
            Log.i(TAG, "Acción ${action.index} ejecutada para ${action.key}")
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "PendingIntent cancelado: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "Error ejecutando la acción", e)
        }
    }
}
