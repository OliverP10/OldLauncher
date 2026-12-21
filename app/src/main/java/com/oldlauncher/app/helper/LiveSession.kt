package com.oldlauncher.app.helper

import android.util.Log
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/** Why a connection ended. [byUs] when this app closed it. */
data class Closed(val code: Int, val reason: String, val byUs: Boolean)

/**
 * One WebSocket connection to Gemini Live. Everything it receives, and its end, arrive in order on [events].
 * Each reconnection is a new [LiveSession], carrying on with a resumption handle.
 */
class LiveSession(private val key: String, private val setup: String) {
    /** A parsed message, or [Closed] once, last. */
    val events = Channel<Any>(Channel.UNLIMITED)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var closing = false

    fun open() {
        val request = Request.Builder().url("${LiveProtocol.URL}?key=$key").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setup)
            }

            override fun onMessage(webSocket: WebSocket, text: String) = received(text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = received(bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish(Closed(code, reason, closing))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(Closed(code, reason, closing))

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val detail = response?.let { "${it.code} ${it.message}" } ?: t.message ?: t.javaClass.simpleName
                Log.w(TAG, "Connection failed: $detail", t)
                finish(Closed(response?.code ?: -1, detail, closing))
            }
        })
    }

    private fun received(text: String) {
        val parsed = runCatching { LiveProtocol.parse(text) }
            .onFailure { Log.w(TAG, "Couldn't read: ${text.take(300)}", it) }
            .getOrDefault(emptyList())
        parsed.forEach { events.trySend(it) }
    }

    private fun finish(closed: Closed) {
        if (events.isClosedForSend) return
        Log.i(TAG, "Closed ${closed.code} ${closed.reason} ${if (closed.byUs) "(by us)" else ""}")
        events.trySend(closed)
        events.close()
    }

    /** False once the connection has gone. */
    fun send(message: String): Boolean = socket?.send(message) ?: false

    fun close() {
        closing = true
        socket?.close(1000, "Finished")
    }

    private companion object {
        const val TAG = "LiveSession"

        val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
