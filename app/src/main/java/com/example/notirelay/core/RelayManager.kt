package com.example.notirelay.core

import android.content.Context
import com.example.notirelay.model.Envelope
import com.example.notirelay.model.NotificationPayload
import com.example.notirelay.transport.BluetoothTransport
import com.example.notirelay.transport.Transport
import com.example.notirelay.transport.WifiTransport

/**
 * Punto central que coordina el transporte, el rol activo y el estado.
 * Es un singleton para que el NotificationListenerService, el servicio en
 * primer plano y la UI compartan la misma instancia de transporte.
 *
 * El canal es bidireccional:
 *  - EMISOR: envía notificaciones (forward) y recibe peticiones de acción, que
 *    ejecuta con [ActionExecutor] sobre su propio sistema.
 *  - RECEPTOR: recibe notificaciones (las entrega a los listeners) y envía
 *    peticiones de acción (sendAction) de vuelta al emisor.
 */
object RelayManager {

    @Volatile
    var role: Transport.Role = Transport.Role.RECEIVER
        private set

    @Volatile
    var state: Transport.State = Transport.State.Idle
        private set

    @Volatile
    var running: Boolean = false
        private set

    private var appContext: Context? = null
    private var transport: Transport? = null

    /** Listeners de UI para reflejar estado y notificaciones recibidas. */
    private val stateListeners = mutableListOf<(Transport.State) -> Unit>()
    private val receiveListeners = mutableListOf<(NotificationPayload) -> Unit>()

    fun addStateListener(l: (Transport.State) -> Unit) {
        stateListeners.add(l)
        l(state)
    }

    fun removeStateListener(l: (Transport.State) -> Unit) {
        stateListeners.remove(l)
    }

    fun addReceiveListener(l: (NotificationPayload) -> Unit) {
        receiveListeners.add(l)
    }

    fun removeReceiveListener(l: (NotificationPayload) -> Unit) {
        receiveListeners.remove(l)
    }

    @Volatile
    var transportType: Prefs.TransportType = Prefs.TransportType.WIFI
        private set

    @Synchronized
    fun start(context: Context, role: Transport.Role) {
        stop()
        this.appContext = context.applicationContext
        this.role = role
        this.transportType = Prefs.getTransportType(context)
        val base: Transport = when (transportType) {
            Prefs.TransportType.WIFI -> WifiTransport(context)
            Prefs.TransportType.BLUETOOTH -> BluetoothTransport(context)
        }
        val t = base.apply {
            onState = { s ->
                state = s
                stateListeners.toList().forEach { it(s) }
            }
            onMessage = { envelope -> handleMessage(envelope) }
        }
        transport = t
        running = true
        t.start(role)
    }

    @Synchronized
    fun stop() {
        transport?.stop()
        transport = null
        running = false
        state = Transport.State.Idle
        stateListeners.toList().forEach { it(state) }
    }

    /** Enruta un mensaje entrante según el rol de este dispositivo. */
    private fun handleMessage(envelope: Envelope) {
        when (envelope) {
            is Envelope.Notification -> {
                // Solo el receptor procesa notificaciones entrantes.
                if (role == Transport.Role.RECEIVER) {
                    receiveListeners.toList().forEach { it(envelope.payload) }
                }
            }
            is Envelope.Action -> {
                // Solo el emisor ejecuta acciones pedidas por el receptor.
                if (role == Transport.Role.SENDER) {
                    appContext?.let { ActionExecutor.execute(it, envelope) }
                }
            }
        }
    }

    /** EMISOR: reenvía una notificación capturada. */
    fun forward(payload: NotificationPayload) {
        if (running && role == Transport.Role.SENDER) {
            transport?.send(Envelope.Notification(payload))
        }
    }

    /** RECEPTOR: pide al emisor ejecutar una acción (con texto opcional). */
    fun sendAction(key: String, index: Int, replyText: String? = null) {
        if (running && role == Transport.Role.RECEIVER) {
            transport?.send(Envelope.Action(key, index, replyText))
        }
    }
}
