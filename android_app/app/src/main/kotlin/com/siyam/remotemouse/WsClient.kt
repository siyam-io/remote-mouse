package com.siyam.remotemouse

import android.util.Base64
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

class WsClient(
    private val onOpen: () -> Unit,
    private val onText: (String) -> Unit,
    private val onBinary: (ByteArray) -> Unit,
    private val onClose: () -> Unit
) {
    private var socket: Socket? = null
    private var out: OutputStream? = null
    private val sendLock = Any()
    @Volatile private var running = false
    private val rng = SecureRandom()

    fun connect(host: String, port: Int, useTls: Boolean) {
        close()
        running = true
        thread(isDaemon = true) {
            try {
                val sock: Socket = if (useTls) {
                    val tm = arrayOf<TrustManager>(object : X509TrustManager {
                        override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
                        override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
                        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                    })
                    val ctx = SSLContext.getInstance("TLS")
                    ctx.init(null, tm, SecureRandom())
                    val s = ctx.socketFactory.createSocket()
                    s.connect(InetSocketAddress(host, port), 2500)
                    s
                } else {
                    val s = Socket()
                    s.connect(InetSocketAddress(host, port), 2500)
                    s
                }
                sock.tcpNoDelay = true
                socket = sock
                out = sock.getOutputStream()

                val keyBytes = ByteArray(16)
                rng.nextBytes(keyBytes)
                val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)

                val req = "GET /ws HTTP/1.1\r\n" +
                    "Host: $host:$port\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $wsKey\r\n" +
                    "Sec-WebSocket-Version: 13\r\n\r\n"
                out?.write(req.toByteArray(Charsets.UTF_8))
                out?.flush()

                val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 16384))
                val headerBuilder = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b == -1) throw Exception("EOF during handshake")
                    headerBuilder.append(b.toChar())
                    val len = headerBuilder.length
                    if (len >= 4 &&
                        headerBuilder[len - 4] == '\r' &&
                        headerBuilder[len - 3] == '\n' &&
                        headerBuilder[len - 2] == '\r' &&
                        headerBuilder[len - 1] == '\n'
                    ) break
                }

                if (!headerBuilder.toString().contains("101")) {
                    throw Exception("Handshake rejected")
                }

                onOpen()

                while (running) {
                    val b1 = input.read()
                    if (b1 == -1) break
                    val b2 = input.read()
                    if (b2 == -1) break

                    val opcode = b1 and 0x0F
                    val masked = (b2 and 0x80) != 0
                    var payloadLen = (b2 and 0x7F).toLong()
                    if (payloadLen == 126L) {
                        payloadLen = input.readUnsignedShort().toLong()
                    } else if (payloadLen == 127L) {
                        payloadLen = input.readLong()
                    }

                    val maskKey = ByteArray(4)
                    if (masked) input.readFully(maskKey)

                    if (payloadLen < 0 || payloadLen > 10_000_000) break
                    val payload = ByteArray(payloadLen.toInt())
                    input.readFully(payload)
                    if (masked) {
                        for (i in payload.indices) {
                            payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                        }
                    }

                    when (opcode) {
                        0x1 -> onText(String(payload, Charsets.UTF_8))
                        0x2 -> onBinary(payload)
                        0x8 -> break // Close
                        0x9 -> sendFrame(0xA, payload) // Pong
                    }
                }
            } catch (_: Exception) {
            } finally {
                val wasRunning = running
                close()
                if (wasRunning) onClose()
            }
        }
    }

    fun sendText(text: String) {
        sendFrame(0x1, text.toByteArray(Charsets.UTF_8))
    }

    fun sendBinary(data: ByteArray) {
        sendFrame(0x2, data)
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        if (!running) return
        val o = out ?: return
        synchronized(sendLock) {
            try {
                val len = payload.size
                val headerSize = 2 + (if (len <= 125) 0 else if (len <= 65535) 2 else 8) + 4
                val frame = ByteArray(headerSize + len)
                frame[0] = (0x80 or opcode).toByte()
                var idx = 2
                when {
                    len <= 125 -> frame[1] = (0x80 or len).toByte()
                    len <= 65535 -> {
                        frame[1] = (0x80 or 126).toByte()
                        frame[2] = ((len shr 8) and 0xFF).toByte()
                        frame[3] = (len and 0xFF).toByte()
                        idx = 4
                    }
                    else -> {
                        frame[1] = (0x80 or 127).toByte()
                        for (i in 0..7) {
                            frame[2 + i] = ((len.toLong() shr ((7 - i) * 8)) and 0xFF).toByte()
                        }
                        idx = 10
                    }
                }
                val mask = ByteArray(4)
                rng.nextBytes(mask)
                System.arraycopy(mask, 0, frame, idx, 4)
                idx += 4
                for (i in 0 until len) {
                    frame[idx + i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                o.write(frame)
                o.flush()
            } catch (_: Exception) {
                close()
            }
        }
    }

    fun close() {
        running = false
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        out = null
    }
}
