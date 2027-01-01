package com.example.notirelay.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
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
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Transporte sobre Bluetooth clásico (RFCOMM), BIDIRECCIONAL.
 *
 *  - RECEPTOR: abre un BluetoothServerSocket con un UUID fijo y espera conexión.
 *    Sobre el socket lee notificaciones y escribe peticiones de acción.
 *
 *  - EMISOR: recorre los dispositivos EMPAREJADOS buscando uno que acepte el
 *    UUID del servicio; sobre el socket escribe notificaciones y lee peticiones.
 *
 * Requisitos: los dos celulares deben estar emparejados previamente en los
 * Ajustes de Bluetooth. Protocolo: un [Envelope] JSON por línea, en ambos sentidos.
 *
 * Permisos: en Android 12+ requiere BLUETOOTH_CONNECT (y BLUETOOTH_SCAN para
 * listar emparejados). La UI solicita estos permisos antes de iniciar.
 */
@SuppressLint("MissingPermission") // los permisos se piden en la UI antes de start()
class BluetoothTransport(context: Context) : Transport {

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override var onState: ((Transport.State) -> Unit)? = null
    override var onMessage: ((Envelope) -> Unit)? = null

    private var role: Transport.Role? = null

    private var serverSocket: BluetoothServerSocket? = null
    @Volatile
    private var activeSocket: BluetoothSocket? = null
    @Volatile
    private var writer: BufferedWriter? = null
    private val outbox = ConcurrentLinkedQueue<Envelope>()
    private var connectJob: Job? = null

    override fun start(role: Transport.Role) {
        this.role = role
        if (adapter == null) {
            onState?.invoke(Transport.State.Error("Este dispositivo no tiene Bluetooth"))
            return
        }
        if (!adapter.isEnabled) {
            onState?.invoke(Transport.State.Error("Activa el Bluetooth y vuelve a iniciar"))
            return
        }
        when (role) {
            Transport.Role.RECEIVER -> startReceiver()
            Transport.Role.SENDER -> startSender()
        }
    }

    override fun stop() {
        runCatching { serverSocket?.close() }
        runCatching { writer?.close() }
        runCatching { activeSocket?.close() }
        serverSocket = null
        activeSocket = null
        writer = null
        connectJob?.cancel()
        scope.coroutineContext.cancel()
        onState?.invoke(Transport.State.Idle)
    }

    override fun send(envelope: Envelope) {
        outbox.add(envelope)
    }

    /**
     * Gestiona una conexión RFCOMM establecida: lanza el bucle escritor (vacía
     * outbox) y el lector (entrega cada Envelope por onMessage). Simétrico para
     * emisor y receptor.
     */
    private fun serveConnection(socket: BluetoothSocket, peerName: String) {
        activeSocket = socket
        val w = BufferedWriter(OutputStreamWriter(socket.outputStream))
        writer = w
        onState?.invoke(Transport.State.Connected(peerName))

        scope.launch {
            try {
                while (scope.isActive && socket.isConnected) {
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
                Log.w(TAG, "Escritor Bluetooth detenido: ${e.message}")
            }
        }

        try {
            val reader = BufferedReader(InputStreamReader(socket.inputStream))
            while (scope.isActive) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                Envelope.fromJson(line)?.let { onMessage?.invoke(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Lector Bluetooth detenido: ${e.message}")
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
                val server = adapter!!.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                serverSocket = server
                while (scope.isActive) {
                    val socket = server.accept() // bloquea hasta una conexión
                    val peer = deviceName(socket.remoteDevice)
                    scope.launch {
                        serveConnection(socket, peer)
                        if (scope.isActive) onState?.invoke(Transport.State.Advertising)
                    }
                }
            } catch (e: Exception) {
                if (scope.isActive) {
                    Log.e(TAG, "Receiver error", e)
                    onState?.invoke(Transport.State.Error(e.message ?: "Error del receptor Bluetooth"))
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // EMISOR
    // ---------------------------------------------------------------------
    private fun startSender() {
        onState?.invoke(Transport.State.Searching)
        connectJob = scope.launch {
            val paired: Set<BluetoothDevice> = runCatching { adapter!!.bondedDevices }
                .getOrDefault(emptySet())
            if (paired.isEmpty()) {
                onState?.invoke(
                    Transport.State.Error("No hay dispositivos emparejados. Empareja el receptor en Ajustes de Bluetooth.")
                )
                return@launch
            }

            for (device in paired) {
                if (!scope.isActive) return@launch
                val socket = runCatching {
                    device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                }.getOrNull() ?: continue

                try {
                    runCatching { adapter!!.cancelDiscovery() }
                    socket.connect() // bloquea; lanza excepción si el device no ofrece el servicio
                    serveConnection(socket, deviceName(device))
                    if (scope.isActive) onState?.invoke(Transport.State.Searching)
                    return@launch
                } catch (e: Exception) {
                    Log.d(TAG, "No conectó a ${deviceName(device)}: ${e.message}")
                    runCatching { socket.close() }
                }
            }

            if (scope.isActive) {
                onState?.invoke(
                    Transport.State.Error("No se encontró un receptor NotiRelay entre los dispositivos emparejados.")
                )
            }
        }
    }

    private fun deviceName(device: BluetoothDevice): String =
        runCatching { device.name }.getOrNull() ?: device.address ?: "dispositivo"

    companion object {
        private const val TAG = "BluetoothTransport"
        private const val SERVICE_NAME = "NotiRelay"
        // UUID fijo del servicio RFCOMM. Debe ser idéntico en emisor y receptor.
        private val SERVICE_UUID: UUID =
            UUID.fromString("6f1b2c3d-4e5a-6b7c-8d9e-0f1a2b3c4d5e")
    }
}
