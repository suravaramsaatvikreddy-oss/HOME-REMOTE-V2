package com.homeremote.app.net

import com.homeremote.app.data.Device
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class TvApp(val id: String, val title: String)
data class TvChannel(val id: String, val number: String, val name: String)
data class TvInput(val id: String, val label: String, val connected: Boolean)

/**
 * LG webOS "SSAP" client over WebSocket (ws://IP:3000 or wss://IP:3001).
 *
 * Flow: connect -> "register" (with saved client-key if any) -> TV shows a PROMPT the first
 * time -> TV replies "registered" with a client-key -> persisted via [onClientKey].
 * D-pad / Back / Home / number keys and the touchpad use the separate "pointer input socket".
 */
class LgTvClient {
    private val http = LanHttp.client
    private val lock = Any()
    private val counter = AtomicInteger(0)
    private val callbacks = ConcurrentHashMap<String, (JSONObject) -> Unit>()
    private val subscriptions = ConcurrentHashMap<String, (JSONObject) -> Unit>()

    @Volatile private var generation = 0
    @Volatile private var ws: WebSocket? = null
    private var pointerWs: WebSocket? = null
    private var pointerConnecting = false
    private val pendingPointer = mutableListOf<(WebSocket) -> Unit>()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    /** Live values pushed by the TV (subscriptions). */
    private val _volume = MutableStateFlow(-1)
    val volume: StateFlow<Int> = _volume.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _foregroundApp = MutableStateFlow<String?>(null)
    val foregroundApp: StateFlow<String?> = _foregroundApp.asStateFlow()

    /** (deviceId, clientKey) when the TV issues a new pairing key. */
    var onClientKey: ((String, String) -> Unit)? = null
    /** (deviceId, macAddress) read from the TV after connecting (used for Wake-on-LAN). */
    var onMacAddress: ((String, String) -> Unit)? = null

    fun connect(device: Device) {
        disconnect()
        val gen = ++generation
        _state.value = ConnectionState.Connecting
        val scheme = if (device.port == 3001) "wss" else "ws"
        val request = try {
            Request.Builder().url("$scheme://${device.host}:${device.port}").build()
        } catch (e: IllegalArgumentException) {
            _state.value = ConnectionState.Error("Invalid address: ${device.host}:${device.port}")
            return
        }
        ws = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) return
                sendRegister(webSocket, device.token)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != generation) return
                runCatching { handle(device, JSONObject(text)) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != generation) return
                _state.value = ConnectionState.Error(
                    "Cannot reach TV (${t.message ?: "connection failed"}). " +
                        "Check IP/port and that the TV is on. Try port 3001 for newer models."
                )
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                _state.value = ConnectionState.Disconnected
            }
        })
    }

    fun disconnect() {
        generation++
        ws?.close(1000, null)
        ws = null
        synchronized(lock) {
            pointerWs?.close(1000, null)
            pointerWs = null
            pointerConnecting = false
            pendingPointer.clear()
        }
        callbacks.clear()
        subscriptions.clear()
        _volume.value = -1
        _foregroundApp.value = null
        _state.value = ConnectionState.Disconnected
    }

    // ---------------------------------------------------------------- protocol

    private fun sendRegister(socket: WebSocket, clientKey: String) {
        val permissions = JSONArray(
            listOf(
                "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
                "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING",
                "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_TV_SCREEN",
                "CONTROL_TV_STANBY", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
                "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE",
                "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "READ_INSTALLED_APPS", "READ_POWER_STATE",
                "READ_COUNTRY_INFO", "READ_SETTINGS", "WRITE_NOTIFICATION_TOAST", "WRITE_SETTINGS"
            )
        )
        val manifest = JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.1")
            .put("permissions", permissions)
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest)
        if (clientKey.isNotBlank()) payload.put("client-key", clientKey)
        socket.send(
            JSONObject().put("type", "register").put("id", REGISTER_ID).put("payload", payload).toString()
        )
    }

    private fun handle(device: Device, msg: JSONObject) {
        val type = msg.optString("type")
        val id = msg.optString("id")
        val payload = msg.optJSONObject("payload") ?: JSONObject()
        when (type) {
            "registered" -> {
                val key = payload.optString("client-key")
                if (key.isNotEmpty() && key != device.token) onClientKey?.invoke(device.id, key)
                _state.value = ConnectionState.Connected
                onConnected(device)
            }
            "response" -> {
                if (id == REGISTER_ID) {
                    if (payload.optString("pairingType") == "PROMPT") _state.value = ConnectionState.WaitingForPairing
                } else {
                    val sub = subscriptions[id]
                    if (sub != null) sub(payload) else callbacks.remove(id)?.invoke(payload)
                }
            }
            "error" -> {
                val err = msg.optString("error", "Unknown error")
                if (id == REGISTER_ID) {
                    _state.value = ConnectionState.Error("Pairing failed: $err")
                } else {
                    val fail = JSONObject().put("returnValue", false).put("error", err)
                    callbacks.remove(id)?.invoke(fail)
                }
            }
        }
    }

    /** Subscribes to live state and reads the TV's MAC once connected. */
    private fun onConnected(device: Device) {
        subscribe("ssap://audio/getVolume") { p ->
            val vs = p.optJSONObject("volumeStatus")
            val vol = vs?.optInt("volume", -1) ?: p.optInt("volume", -1)
            if (vol >= 0) _volume.value = vol
            _muted.value = vs?.optBoolean("muteStatus", false)
                ?: (p.optBoolean("muted", false) || p.optBoolean("mute", false))
        }
        subscribe("ssap://com.webos.applicationManager/getForegroundAppInfo") { p ->
            val app = p.optString("appId")
            if (app.isNotEmpty()) _foregroundApp.value = app
        }
        request("ssap://com.webos.service.connectionmanager/getinfo") { p ->
            val wired = p.optJSONObject("wired")?.optString("state") == "connected"
            val mac = (if (wired) p.optJSONObject("wiredInfo") else p.optJSONObject("wifiInfo"))
                ?.optString("macAddress").orEmpty()
                .ifEmpty { p.optJSONObject("wifiInfo")?.optString("macAddress").orEmpty() }
                .ifEmpty { p.optJSONObject("wiredInfo")?.optString("macAddress").orEmpty() }
            if (mac.isNotEmpty()) onMacAddress?.invoke(device.id, mac.uppercase())
        }
    }

    /** Low-level SSAP request, e.g. request("ssap://audio/volumeUp"). */
    fun request(uri: String, payload: JSONObject? = null, callback: ((JSONObject) -> Unit)? = null) {
        val socket = ws ?: return
        val id = "req_${counter.incrementAndGet()}"
        if (callback != null) callbacks[id] = callback
        val m = JSONObject().put("type", "request").put("id", id).put("uri", uri)
        if (payload != null) m.put("payload", payload)
        socket.send(m.toString())
    }

    /** Subscription: the callback fires now and again every time the value changes on the TV. */
    fun subscribe(uri: String, payload: JSONObject? = null, callback: (JSONObject) -> Unit) {
        val socket = ws ?: return
        val id = "sub_${counter.incrementAndGet()}"
        subscriptions[id] = callback
        val m = JSONObject().put("type", "subscribe").put("id", id).put("uri", uri)
        if (payload != null) m.put("payload", payload)
        socket.send(m.toString())
    }

    // ---------------------------------------------------------------- pointer / button socket

    /** Remote button: UP DOWN LEFT RIGHT ENTER BACK HOME EXIT MENU INFO RED GREEN YELLOW BLUE DASH ASTERISK 0-9 */
    fun sendButton(name: String) = withPointer { it.send("type:button\nname:$name\n\n") }

    /** Magic-remote style cursor on the TV. */
    fun pointerMove(dx: Int, dy: Int) = withPointer { it.send("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n") }
    fun pointerClick() = withPointer { it.send("type:click\n\n") }
    fun pointerScroll(dy: Int) = withPointer { it.send("type:scroll\ndx:0\ndy:$dy\n\n") }

    private fun withPointer(action: (WebSocket) -> Unit) {
        val gen = generation
        synchronized(lock) {
            pointerWs?.let { action(it); return }
            pendingPointer += action
            if (pointerConnecting) return
            pointerConnecting = true
        }
        request("ssap://com.webos.service.networkinput/getPointerInputSocket") { payload ->
            val path = payload.optString("socketPath")
            if (path.isEmpty() || gen != generation) {
                synchronized(lock) { pointerConnecting = false; pendingPointer.clear() }
                return@request
            }
            val req = try { Request.Builder().url(path).build() } catch (e: IllegalArgumentException) {
                synchronized(lock) { pointerConnecting = false; pendingPointer.clear() }
                return@request
            }
            http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val actions: List<(WebSocket) -> Unit>
                    synchronized(lock) {
                        pointerWs = webSocket
                        pointerConnecting = false
                        actions = pendingPointer.toList()
                        pendingPointer.clear()
                    }
                    actions.forEach { it(webSocket) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = resetPointer(webSocket)
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = resetPointer(webSocket)
            })
        }
    }

    private fun resetPointer(socket: WebSocket) {
        synchronized(lock) {
            if (pointerWs === socket) pointerWs = null
            pointerConnecting = false
            pendingPointer.clear()
        }
    }

    // ---------------------------------------------------------------- audio / channels / media

    fun volumeUp() = request("ssap://audio/volumeUp")
    fun volumeDown() = request("ssap://audio/volumeDown")
    fun setVolume(level: Int) = request("ssap://audio/setVolume", JSONObject().put("volume", level.coerceIn(0, 100)))
    fun toggleMute() = request("ssap://audio/setMute", JSONObject().put("mute", !_muted.value))
    fun channelUp() = request("ssap://tv/channelUp")
    fun channelDown() = request("ssap://tv/channelDown")

    fun play() = request("ssap://media.controls/play")
    fun pause() = request("ssap://media.controls/pause")
    fun stop() = request("ssap://media.controls/stop")
    fun rewind() = request("ssap://media.controls/rewind")
    fun fastForward() = request("ssap://media.controls/fastForward")

    fun listChannels(callback: (List<TvChannel>) -> Unit) {
        request("ssap://tv/getChannelList") { p ->
            val arr = p.optJSONArray("channelList") ?: JSONArray()
            callback((0 until arr.length()).mapNotNull {
                val o = arr.optJSONObject(it) ?: return@mapNotNull null
                val id = o.optString("channelId")
                if (id.isEmpty()) null else TvChannel(id, o.optString("channelNumber"), o.optString("channelName", id))
            })
        }
    }

    fun openChannel(channelId: String) = request("ssap://tv/openChannel", JSONObject().put("channelId", channelId))

    // ---------------------------------------------------------------- power / display

    fun powerOff() = request("ssap://system/turnOff")
    fun screenOff() = request("ssap://com.webos.service.tvpower/power/turnOffScreen")
    fun screenOn() = request("ssap://com.webos.service.tvpower/power/turnOnScreen")

    fun set3d(on: Boolean) =
        request(if (on) "ssap://com.webos.service.tv.display/set3DOn" else "ssap://com.webos.service.tv.display/set3DOff")

    fun setPictureMode(mode: String) = request(
        "ssap://settings/setSystemSettings",
        JSONObject().put("category", "picture").put("settings", JSONObject().put("pictureMode", mode))
    )

    fun setSoundOutput(output: String) = request(
        "ssap://com.webos.service.apiadapter/audio/changeSoundOutput", JSONObject().put("output", output)
    )

    fun toast(message: String) =
        request("ssap://system.notifications/createToast", JSONObject().put("message", message))

    // ---------------------------------------------------------------- on-screen keyboard (IME)

    /** Types into the text field currently focused on the TV (search box, login form ...). */
    fun typeText(text: String) =
        request("ssap://com.webos.service.ime/insertText", JSONObject().put("text", text).put("replace", 0))
    fun backspace(count: Int = 1) =
        request("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", count))
    fun imeEnter() = request("ssap://com.webos.service.ime/sendEnterKey")

    // ---------------------------------------------------------------- apps / inputs

    fun launchApp(appId: String, params: JSONObject? = null) {
        val p = JSONObject().put("id", appId)
        if (params != null) p.put("params", params)
        request("ssap://system.launcher/launch", p)
    }

    fun closeApp(appId: String) = request("ssap://system.launcher/close", JSONObject().put("id", appId))

    /** YouTube links open in the YouTube app, anything else in the TV web browser. */
    fun openUrl(url: String) {
        val u = url.trim()
        if (u.contains("youtube.com") || u.contains("youtu.be")) {
            launchApp("youtube.leanback.v4", JSONObject().put("contentTarget", u))
        } else {
            launchApp("com.webos.app.browser", JSONObject().put("target", if (u.startsWith("http")) u else "https://$u"))
        }
    }

    fun switchInput(inputId: String) = request("ssap://tv/switchInput", JSONObject().put("inputId", inputId))

    fun listApps(callback: (List<TvApp>) -> Unit) {
        request("ssap://com.webos.applicationManager/listLaunchPoints") { p ->
            val arr = p.optJSONArray("launchPoints") ?: JSONArray()
            callback((0 until arr.length()).mapNotNull {
                val o = arr.optJSONObject(it) ?: return@mapNotNull null
                val id = o.optString("id")
                if (id.isEmpty()) null else TvApp(id, o.optString("title", id))
            }.sortedBy { it.title.lowercase() })
        }
    }

    fun listInputs(callback: (List<TvInput>) -> Unit) {
        request("ssap://tv/getExternalInputList") { p ->
            val arr = p.optJSONArray("devices") ?: JSONArray()
            callback((0 until arr.length()).mapNotNull {
                val o = arr.optJSONObject(it) ?: return@mapNotNull null
                val id = o.optString("id")
                if (id.isEmpty()) null else TvInput(id, o.optString("label", id), o.optBoolean("connected", false))
            })
        }
    }

    /** Model name + webOS version as readable text. */
    fun getTvInfo(callback: (String) -> Unit) {
        request("ssap://system/getSystemInfo") { sys ->
            request("ssap://com.webos.service.update/getCurrentSWInformation") { sw ->
                val lines = buildList {
                    val model = sw.optString("model_name").ifEmpty { sys.optString("modelName") }
                    if (model.isNotEmpty()) add("Model: $model")
                    if (sw.has("major_ver")) add("webOS firmware: ${sw.optString("major_ver")}.${sw.optString("minor_ver")}")
                    if (sw.optString("product_name").isNotEmpty()) add("Product: ${sw.optString("product_name")}")
                    val err = sw.optString("error")
                    if (isEmpty()) add(if (err.isNotEmpty()) "TV did not return info ($err)" else "TV did not return info")
                }
                callback(lines.joinToString("\n"))
            }
        }
    }

    private companion object {
        const val REGISTER_ID = "register_0"
    }
}
