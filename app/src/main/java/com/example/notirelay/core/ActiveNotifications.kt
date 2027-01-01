package com.example.notirelay.core

import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

/**
 * Guarda, en el lado EMISOR, las notificaciones activas indexadas por su clave
 * (StatusBarNotification.key). Se usa para ejecutar una acción cuando el
 * receptor la solicita: el PendingIntent/RemoteInput vive aquí, en el sistema
 * del emisor, que es el único lugar donde puede dispararse.
 *
 * Solo se conserva la referencia mientras la notificación está activa; al
 * retirarse se elimina para no filtrar objetos del sistema.
 */
object ActiveNotifications {

    private val map = ConcurrentHashMap<String, StatusBarNotification>()

    fun put(sbn: StatusBarNotification) {
        map[sbn.key] = sbn
    }

    fun remove(key: String) {
        map.remove(key)
    }

    fun get(key: String): StatusBarNotification? = map[key]

    fun clear() = map.clear()
}
