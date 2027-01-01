package com.example.notirelay.transport

import com.example.notirelay.model.Envelope

/**
 * Abstracción del canal de comunicación entre los dos celulares.
 *
 * El canal es BIDIRECCIONAL: el emisor envía notificaciones al receptor, y el
 * receptor puede enviar peticiones de acción de vuelta al emisor (para ejecutar
 * acciones o responder). Todos los mensajes viajan envueltos en [Envelope],
 * uno por línea JSON.
 *
 * Implementaciones: [WifiTransport] (NSD + sockets TCP) y [BluetoothTransport]
 * (RFCOMM). Añadir un transporte nuevo no obliga a tocar servicios ni UI.
 */
interface Transport {

    /** Rol del dispositivo en esta sesión. */
    enum class Role { SENDER, RECEIVER }

    /** Estado del transporte, para reflejarlo en la UI. */
    sealed interface State {
        data object Idle : State
        data object Searching : State          // el emisor busca receptores
        data object Advertising : State        // el receptor se anuncia
        data class Connected(val peerName: String) : State
        data class Error(val message: String) : State
    }

    /** Arranca el transporte en el rol indicado. */
    fun start(role: Role)

    /** Detiene el transporte y libera recursos. */
    fun stop()

    /** Envía un mensaje al peer (notificación si SENDER, acción si RECEIVER). */
    fun send(envelope: Envelope)

    /** Callback: cambió el estado de la conexión. */
    var onState: ((State) -> Unit)?

    /** Callback: llegó un mensaje del peer. */
    var onMessage: ((Envelope) -> Unit)?
}
