package com.example.notirelay.model

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Sobre que envuelve todos los mensajes del protocolo, en ambos sentidos.
 * Una línea de texto = un Envelope JSON terminado en '\n'.
 *
 *  - NOTIFICATION  (emisor → receptor): una notificación nueva con sus acciones.
 *  - ACTION        (receptor → emisor): petición de ejecutar la acción [index]
 *                  de la notificación [key], opcionalmente con [replyText] para
 *                  las acciones de respuesta con texto (RemoteInput).
 */
sealed class Envelope {

    data class Notification(val payload: NotificationPayload) : Envelope()

    data class Action(
        val key: String,
        val index: Int,
        val replyText: String? = null
    ) : Envelope()

    fun toJson(): String {
        val root = JsonObject()
        when (this) {
            is Notification -> {
                root.addProperty("type", TYPE_NOTIFICATION)
                root.add("payload", gson.toJsonTree(payload))
            }
            is Action -> {
                root.addProperty("type", TYPE_ACTION)
                root.add("action", gson.toJsonTree(this))
            }
        }
        return gson.toJson(root)
    }

    companion object {
        private val gson = Gson()
        private const val TYPE_NOTIFICATION = "notification"
        private const val TYPE_ACTION = "action"

        fun fromJson(json: String): Envelope? = try {
            val root = JsonParser.parseString(json).asJsonObject
            when (root.get("type")?.asString) {
                TYPE_NOTIFICATION ->
                    Notification(gson.fromJson(root.get("payload"), NotificationPayload::class.java))
                TYPE_ACTION ->
                    gson.fromJson(root.get("action"), Action::class.java)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}
