package com.example.notirelay.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.example.notirelay.model.Envelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Transporte sobre red local WiFi, BIDIRECCIONAL.
 *
 *  - RECEPTOR: abre un ServerSocket en un puerto libre y lo publica vía NSD
 *    (Network Service Discovery). Acepta la conexión y, sobre el mismo socket,
 *    lee notificaciones entrantes y escribe peticiones de acción salientes.
 *
 *  - EMISOR: descubre al receptor por NSD, abre un socket cliente y, sobre él,
 *    escribe notificaciones y lee peticiones de acción del receptor.
 *
 * Protocolo: un [Envelope] JSON por línea, terminada en '\n', en ambos sentidos.
 */
class WifiTransport(context: Context) : Transport {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override var onState: ((Transport.State) -> Unit)? = null
    override var onMessage: ((Envelope) -> Unit)? = null

    private var role: Transport.Role? = null

    private var serverSocket: ServerSocket? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    @Volatile
    private var activeSocket: Socket? = null
    @Volatile
    private var writer: BufferedWriter? = null

    // Mensajes pendientes de envío (funciona para ambos roles).
    private val outbox = ConcurrentLinkedQueue<Envelope>()
    private var connectJob: Job? = null

    override fun start(role: Transport.Role) {
        this.role = role
        when (role) {
            Transport.Role.RECEIVER -> startReceiver()
            Transport.Role.SENDER -> startSender()
        }
    }

    override fun stop() {
        runCatching { registrationListener?.let { nsdManager.unregisterService(it) } }
        runCatching { discoveryListener?.let { nsdManager.stopServiceDiscovery(it) } }
        registrationListener = null
        discoveryListener = null
        runCatching { writer?.close() }
        runCatching { activeSocket?.close() }
        runCatching { serverSocket?.close() }
        writer = null
        activeSocket = null
        serverSocket = null
        connectJob?.cancel()
        scope.coroutineContext.cancel()
        onState?.invoke(Transport.State.Idle)
    }

    override fun send(envelope: Envelope) {
        outbox.add(envelope)
    }

    /**
     * Gestiona una conexión establecida: lanza el bucle lector (entrega cada
     * Envelope por onMessage) y el bucle escritor (vacía la cola outbox).
     * Vale para emisor y receptor porque el canal es simétrico.
     */
    private fun serveConnection(socket: Socket, peerName: String) {
        activeSocket = socket
        val w = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
        writer = w
        onState?.invoke(Transport.State.Connected(peerName))

        // Escritor
        scope.launch {
            try {
                while (scope.isActive && !socket.isClosed) {
                    val msg = outbox.poll()
                    if (msg != null) {
                        w.write(msg.toJson())
                        w.write("\n")
                        w.flush()
                    } else {
                        Thread.sleep(80)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Escritor detenido: ${e.message}")
            }
        }

        // Lector (en esta corrutina)
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            while (scope.isActive) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                Envelope.fromJson(line)?.let { onMessage?.invoke(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lector detenido: ${e.message}")
        } finally {
            runCatching { socket.close() }
            if (activeSocket === socket) {
                activeSocket = null
                writer = null
            }
        }
    }

    // ---------------------------------------------------------------------
    // RECEPTOR
    // ---------------------------------------------------------------------
    private fun startReceiver() {
        onState?.invoke(Transport.State.Advertising)
        scope.launch {
            try {
                val server = ServerSocket(0)
                serverSocket = server
                registerService(server.localPort)

                while (scope.isActive && !server.isClosed) {
                    val socket = server.accept()
                    val peer = socket.inetAddress?.hostAddress ?: "emisor"
                    scope.launch {
                        serveConnection(socket, peer)
                        if (scope.isActive) onState?.invoke(Transport.State.Advertising)
                    }
                }
            } catch (e: Exception) {
                if (scope.isActive) {
                    Log.e(TAG, "Receiver error", e)
                    onState?.invoke(Transport.State.Error(e.message ?: "Error del receptor"))
                }
            }
        }
    }

    private fun registerService(port: Int) {
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.i(TAG, "Servicio NSD registrado: ${info.serviceName}")
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                onState?.invoke(Transport.State.Error("Fallo al anunciar el servicio ($errorCode)"))
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    // ---------------------------------------------------------------------
    // EMISOR
    // ---------------------------------------------------------------------
    private fun startSender() {
        onState?.invoke(Transport.State.Searching)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.i(TAG, "Descubrimiento iniciado")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.trimEnd('.') == SERVICE_TYPE.trimEnd('.') &&
                    service.serviceName.startsWith(SERVICE_NAME)
                ) {
                    resolveService(service)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                Log.w(TAG, "Servicio perdido: ${service.serviceName}")
                if (scope.isActive) onState?.invoke(Transport.State.Searching)
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onState?.invoke(Transport.State.Error("No se pudo buscar receptores ($errorCode)"))
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun resolveService(service: NsdServiceInfo) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Fallo al resolver ($errorCode)")
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host
                val port = info.port
                if (host != null && activeSocket == null) {
                    connectTo(host, port)
                }
            }
        }
        @Suppress("DEPRECATION")
        nsdManager.resolveService(service, resolveListener)
    }

    private fun connectTo(host: InetAddress, port: Int) {
        connectJob?.cancel()
        connectJob = scope.launch {
            try {
                val socket = Socket(host, port)
                serveConnection(socket, host.hostAddress ?: "receptor")
                if (scope.isActive) onState?.invoke(Transport.State.Searching)
            } catch (e: Exception) {
                Log.e(TAG, "Error del emisor", e)
                if (scope.isActive) onState?.invoke(Transport.State.Searching)
            }
        }
    }

    companion object {
        private const val TAG = "WifiTransport"
        private const val SERVICE_TYPE = "_notirelay._tcp."
        private val SERVICE_NAME = "NotiRelay-" + (Build.MODEL ?: "device")
    }
}
