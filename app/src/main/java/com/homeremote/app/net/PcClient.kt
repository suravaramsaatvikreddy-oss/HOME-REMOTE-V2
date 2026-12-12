package com.homeremote.app.net

import com.homeremote.app.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Client for the companion receiver (receiver/windows/pc_receiver.py).
 * Protocol: newline-delimited JSON over TCP. First line must be {"cmd":"auth","token":"..."}.
 */
class PcClient(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private var job: Job? = null
    @Volatile private var outbox: Channel<String>? = null
    private val pendingDx = AtomicInteger()
    private val pendingDy = AtomicInteger()

    fun connect(device: Device) {
        disconnect()
        _state.value = ConnectionState.Connecting
        val box = Channel<String>(Channel.UNLIMITED)
        outbox = box
        job = scope.launch(Dispatchers.IO) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(device.host, device.port), 5000)
                socket.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val out = socket.getOutputStream()
                fun write(line: String) {
                    out.write((line + "\n").toByteArray(Charsets.UTF_8))
                    out.flush()
                }

                write(JSONObject().put("cmd", "auth").put("token", device.token).toString())
                val first = reader.readLine() ?: throw IOException("Receiver closed the connection")
                val reply = JSONObject(first)
                if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "Authentication failed"))
                socket.soTimeout = 0
                _state.value = ConnectionState.Connected

                // Drain replies; when the server goes away, close the socket so the sender notices.
                launch {
                    try { while (reader.readLine() != null) { /* ignore */ } } catch (_: IOException) { }
                    runCatching { socket.close() }
                }

                while (isActive) {
                    if (socket.isClosed) throw IOException("Connection lost")
                    val m = box.tryReceive().getOrNull()
                    if (m != null) { write(m); continue }
                    val x = pendingDx.getAndSet(0)
                    val y = pendingDy.getAndSet(0)
                    if (x != 0 || y != 0) {
                        write(JSONObject().put("cmd", "move").put("dx", x).put("dy", y).toString())
                    } else {
                        delay(8)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    _state.value = ConnectionState.Error(
                        when (e) {
                            is java.net.SocketTimeoutException -> "Timed out. Is the receiver running and the firewall open?"
                            is java.net.ConnectException -> "Connection refused. Start pc_receiver.py and check IP/port."
                            else -> e.message ?: "Connection failed"
                        }
                    )
                }
            } finally {
                runCatching { socket.close() }
                box.close()
            }
        }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        outbox = null
        pendingDx.set(0)
        pendingDy.set(0)
        _state.value = ConnectionState.Disconnected
    }

    // ---------------------------------------------------------------- commands

    private fun send(json: JSONObject) {
        outbox?.trySend(json.toString())
    }

    private fun flushMove() {
        val x = pendingDx.getAndSet(0)
        val y = pendingDy.getAndSet(0)
        if (x != 0 || y != 0) send(JSONObject().put("cmd", "move").put("dx", x).put("dy", y))
    }

    fun mouseMove(dx: Int, dy: Int) {
        pendingDx.addAndGet(dx)
        pendingDy.addAndGet(dy)
    }

    fun click(button: String = "left", double: Boolean = false) {
        flushMove()
        send(JSONObject().put("cmd", "click").put("button", button).put("double", double))
    }

    /** Raw wheel units; 120 = one notch. Positive scrolls up. */
    fun scroll(amount: Int) {
        flushMove()
        send(JSONObject().put("cmd", "scroll").put("amount", amount))
    }

    fun text(text: String) = send(JSONObject().put("cmd", "text").put("text", text))
    fun key(name: String) = send(JSONObject().put("cmd", "key").put("key", name))
    fun combo(vararg keys: String) = send(JSONObject().put("cmd", "combo").put("keys", JSONArray(keys.toList())))
    fun power(action: String) = send(JSONObject().put("cmd", "power").put("action", action))
}
