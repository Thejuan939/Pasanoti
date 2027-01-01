package com.example.notirelay.model

/**
 * Una acción de notificación reenviada al receptor. Solo viaja la información
 * necesaria para dibujar el botón y, al pulsarlo, pedir al emisor que la
 * ejecute: el texto del botón, su índice dentro de la notificación original y
 * si admite respuesta con texto (RemoteInput, ej. "Responder" de WhatsApp).
 *
 * El PendingIntent real NO viaja: pertenece al sistema del emisor y solo puede
 * dispararse allí. Por eso se identifica la acción por [index].
 */
data class NotificationAction(
    val index: Int,
    val title: String,
    val hasRemoteInput: Boolean
)

/**
 * Representa una notificación capturada en el celular EMISOR y que se
 * reenvía al celular RECEPTOR.
 *
 * [key] es el identificador estable de la notificación en el emisor
 * (StatusBarNotification.key). El receptor lo devuelve al emisor para indicar
 * qué notificación y qué acción ejecutar.
 */
data class NotificationPayload(
    val key: String = "",
    val appLabel: String,   // Nombre legible de la app origen (ej. "WhatsApp")
    val packageName: String,
    val title: String,
    val text: String,
    val postedAt: Long,     // timestamp en el emisor
    val sourceDevice: String, // nombre del celular emisor
    val actions: List<NotificationAction> = emptyList()
)
