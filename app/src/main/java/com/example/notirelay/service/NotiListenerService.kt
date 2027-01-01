package com.example.notirelay.service

import android.app.Notification
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.notirelay.core.ActiveNotifications
import com.example.notirelay.core.Prefs
import com.example.notirelay.core.RelayManager
import com.example.notirelay.model.NotificationAction
import com.example.notirelay.model.NotificationPayload
import com.example.notirelay.transport.Transport

/**
 * Escucha TODAS las notificaciones del sistema (requiere que el usuario
 * conceda el acceso especial en Ajustes > Acceso a notificaciones).
 *
 * Solo reenvía cuando el dispositivo está en rol EMISOR y el relay está activo.
 * Ignora las notificaciones propias para evitar bucles.
 *
 * Además guarda cada notificación activa en [ActiveNotifications] para poder
 * ejecutar sus acciones (PendingIntent) cuando el receptor lo solicite.
 */
class NotiListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (RelayManager.role != Transport.Role.SENDER || !RelayManager.running) return

        // No reenviar las notificaciones de esta misma app.
        if (sbn.packageName == packageName) return

        // Filtro por aplicación (lado emisor): si hay apps seleccionadas, solo
        // se reenvían esas; si no hay ninguna, se reenvían todas.
        if (!Prefs.isAppAllowed(applicationContext, sbn.packageName)) return

        // Ignorar notificaciones no "despejables" / en curso (ej. "reproduciendo",
        // servicios en primer plano) para reducir ruido. Ajustable según gusto.
        if (sbn.isOngoing) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

        // Descartar notificaciones vacías (grupos resumen, etc.)
        if (title.isBlank() && text.isBlank()) return

        // Extraer las acciones (texto del botón, índice y si admite respuesta).
        val actions = extractActions(sbn)

        // Guardar la notificación activa para poder ejecutar sus acciones luego.
        if (actions.isNotEmpty()) {
            ActiveNotifications.put(sbn)
        }

        val payload = NotificationPayload(
            key = sbn.key,
            appLabel = appLabel(sbn.packageName),
            packageName = sbn.packageName,
            title = title,
            text = text,
            postedAt = sbn.postTime,
            sourceDevice = Build.MODEL ?: "Celular",
            actions = actions
        )
        RelayManager.forward(payload)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Liberar la referencia cuando la notificación deja de estar activa.
        sbn?.key?.let { ActiveNotifications.remove(it) }
    }

    private fun extractActions(sbn: StatusBarNotification): List<NotificationAction> {
        val actions = sbn.notification?.actions ?: return emptyList()
        return actions.mapIndexedNotNull { index, action ->
            val label = action.title?.toString()?.trim().orEmpty()
            if (label.isBlank()) return@mapIndexedNotNull null
            NotificationAction(
                index = index,
                title = label,
                hasRemoteInput = !action.remoteInputs.isNullOrEmpty()
            )
        }
    }

    private fun appLabel(pkg: String): String = try {
        val pm = packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        }
        pm.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg
    }
}
