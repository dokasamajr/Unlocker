package com.unlocker.app.tgws

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class SocksEndpoint(
    val host: String = "127.0.0.1",
    val port: Int = 1085,
)

class RawWebSocketClient private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: BufferedOutputStream,
) : Closeable {

    private val writeLock = Any()
    @Volatile
    private var closed = false
    @Volatile
    var lastActivityMs: Long = System.currentTimeMillis()
        private set
    private val fragBuffer = ByteArrayOutputStream()

    val isClosed: Boolean
        get() = closed || socket.isClosed || !socket.isConnected

    fun isHealthyForPool(): Boolean {
        if (isClosed || socket.isInputShutdown || socket.isOutputShutdown) return false
        return try {
            input.available() == 0
        } catch (_: Exception) {
            false
        }
    }

    fun setReadTimeout(timeoutMs: Int) {
        if (isClosed) return
        try {
            socket.soTimeout = timeoutMs
        } catch (_: Exception) {
        }
    }

    fun sendBinary(payload: ByteArray) {
        val frame = buildFrame(OP_BINARY, payload, mask = true)
        synchronized(writeLock) {
            output.write(frame)
            output.flush()
        }
        lastActivityMs = System.currentTimeMillis()
    }

    fun sendBatch(payloads: List<ByteArray>) {
        if (payloads.isEmpty()) return
        synchronized(writeLock) {
            for (part in payloads) {
                output.write(buildFrame(OP_BINARY, part, mask = true))
            }
            output.flush()
        }
        lastActivityMs = System.currentTimeMillis()
    }

    fun recv(): ByteArray? {
        while (!closed) {
            val frame = try {
                readFrame(input, MAX_MESSAGE_LEN - fragBuffer.size())
            } catch (_: EOFException) {
                return null
            }
            lastActivityMs = System.currentTimeMillis()
            when (frame.opcode) {
                OP_CLOSE -> {
                    try {
                        val echo = if (frame.payload.size >= 2) frame.payload.copyOfRange(0, 2) else ByteArray(0)
                        synchronized(writeLock) {
                            output.write(buildFrame(OP_CLOSE, echo, mask = true))
                            output.flush()
                        }
                    } catch (_: Exception) {
                    }
                    closed = true
                    return null
                }

                OP_PING -> {
                    try {
                        synchronized(writeLock) {
                            output.write(buildFrame(OP_PONG, frame.payload, mask = true))
                            output.flush()
                        }
                    } catch (_: Exception) {
                    }
                }

                OP_PONG -> Unit

                OP_CONT, OP_TEXT, OP_BINARY -> {
                    if (frame.fin && fragBuffer.size() == 0) {
                        return frame.payload
                    }
                    fragBuffer.write(frame.payload)
                    if (frame.fin) {
                        val complete = fragBuffer.toByteArray()
                        fragBuffer.reset()
                        return complete
                    }
                }
            }
        }
        return null
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    data class WsFrame(
        val opcode: Int,
        val payload: ByteArray,
        val fin: Boolean,
    )

    companion object {
        const val OP_CONT = 0x0
        const val OP_TEXT = 0x1
        const val OP_BINARY = 0x2
        const val OP_CLOSE = 0x8
        const val OP_PING = 0x9
        const val OP_PONG = 0xA
        const val MAX_MESSAGE_LEN = 16 * 1024 * 1024
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val MAX_HANDSHAKE_MS = 15_000L
        private val handshakeTimer = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "unlocker-ws-handshake").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private val secureRandom = SecureRandom()
        private val sslSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        private val ipv4Regex = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

        fun buildSocks5ConnectRequest(connectHost: String, connectPort: Int): ByteArray {
            val portHi = ((connectPort ushr 8) and 0xFF).toByte()
            val portLo = (connectPort and 0xFF).toByte()

            val ipv4Match = ipv4Regex.matchEntire(connectHost)
            if (ipv4Match != null) {
                val octets = ipv4Match.groupValues.drop(1).map { it.toInt() }
                if (octets.all { it in 0..255 }) {
                    return byteArrayOf(
                        0x05, 0x01, 0x00, 0x01,
                        octets[0].toByte(), octets[1].toByte(), octets[2].toByte(), octets[3].toByte(),
                        portHi, portLo,
                    )
                }
            }

            val hostBytes = connectHost.toByteArray(StandardCharsets.US_ASCII)
            require(hostBytes.size in 1..255) { "Invalid host length: $connectHost" }
            val req = ByteArray(4 + 1 + hostBytes.size + 2)
            req[0] = 0x05
            req[1] = 0x01
            req[2] = 0x00
            req[3] = 0x03
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = portHi
            req[6 + hostBytes.size] = portLo
            return req
        }

        fun openTcpViaOptionalSocks(
            connectHost: String,
            connectPort: Int,
            socks: SocksEndpoint?,
            timeoutMs: Int = 8000,
        ): Socket {
            val sock = Socket()
            try {
                connectTcp(sock, connectHost, connectPort, socks, timeoutMs)
                return sock
            } catch (e: Exception) {
                runCatching { sock.close() }
                throw e
            }
        }

        private fun connectTcp(
            sock: Socket,
            connectHost: String,
            connectPort: Int,
            socks: SocksEndpoint?,
            timeoutMs: Int,
        ) {
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress(socks?.host ?: connectHost, socks?.port ?: connectPort), timeoutMs)

            if (socks != null) {
                val out = sock.getOutputStream()
                val inp = DataInputStream(sock.getInputStream())

                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()

                val ver = inp.readUnsignedByte()
                val method = inp.readUnsignedByte()
                if (ver != 0x05 || method != 0x00) {
                    throw IOException("SOCKS5 auth failed: ver=$ver method=$method")
                }

                val req = buildSocks5ConnectRequest(connectHost, connectPort)
                out.write(req)
                out.flush()

                val repVer = inp.readUnsignedByte()
                val repCode = inp.readUnsignedByte()
                inp.readUnsignedByte()
                val atyp = inp.readUnsignedByte()
                if (repVer != 0x05 || repCode != 0x00) {
                    throw IOException("SOCKS5 connect to $connectHost:$connectPort failed: code=$repCode")
                }
                when (atyp) {
                    0x01 -> inp.readFully(ByteArray(4 + 2))
                    0x04 -> inp.readFully(ByteArray(16 + 2))
                    0x03 -> {
                        val len = inp.readUnsignedByte()
                        inp.readFully(ByteArray(len + 2))
                    }
                    else -> throw IOException("SOCKS5 unknown ATYP=$atyp")
                }
            }
            sock.soTimeout = 0
        }

        fun connect(
            connectHost: String,
            domainHeader: String,
            path: String = "/apiws",
            sniHost: String = domainHeader,
            verifyHostname: String = domainHeader,
            socks: SocksEndpoint? = null,
            timeoutMs: Int = 8500,
            secure: Boolean = true,
        ): RawWebSocketClient {
            val port = if (secure) 443 else 80
            val rawSock = Socket()
            val handshakeFinished = AtomicBoolean(false)
            val deadline = handshakeTimer.schedule(
                { if (handshakeFinished.compareAndSet(false, true)) runCatching { rawSock.close() } },
                MAX_HANDSHAKE_MS,
                TimeUnit.MILLISECONDS,
            )
            try {
                connectTcp(rawSock, connectHost, port, socks, timeoutMs)
                rawSock.soTimeout = timeoutMs
                val transportSock: Socket = if (secure) {
                    val sslSock = sslSocketFactory.createSocket(rawSock, sniHost, 443, true) as SSLSocket
                    sslSock.tcpNoDelay = true
                    val params = sslSock.sslParameters
                    val useDirectHttpsVerification = sniHost.equals(verifyHostname, ignoreCase = true)
                    params.endpointIdentificationAlgorithm = if (useDirectHttpsVerification) "HTTPS" else null
                    params.serverNames = listOf(SNIHostName(sniHost))
                    sslSock.sslParameters = params
                    sslSock.startHandshake()

                    if (!useDirectHttpsVerification) {
                        val leafCert = sslSock.session.peerCertificates.firstOrNull() as? X509Certificate
                        if (leafCert == null || !verifyCertificateHostname(leafCert, verifyHostname)) {
                            throw SSLHandshakeException(
                                "TLS certificate mismatch for $verifyHostname (peer=${sslSock.session.peerPrincipal})"
                            )
                        }
                    }
                    sslSock
                } else {
                    rawSock
                }

                val out = BufferedOutputStream(transportSock.outputStream, 32 * 1024)
                val inp = DataInputStream(BufferedInputStream(transportSock.inputStream, 32 * 1024))

                val keyBytes = ByteArray(16).also(secureRandom::nextBytes)
                val wsKey = Base64.getEncoder().encodeToString(keyBytes)

                val request = buildString {
                    append("GET $path HTTP/1.1\r\n")
                    append("Host: $domainHeader\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $wsKey\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("Sec-WebSocket-Protocol: binary\r\n")
                    append("\r\n")
                }
                out.write(request.toByteArray(StandardCharsets.US_ASCII))
                out.flush()

                var headerBytesLeft = MAX_HEADER_BYTES
                fun nextHeaderLine(): String {
                    val (line, byteCount) = readAsciiLine(inp, minOf(MAX_HEADER_LINE_BYTES, headerBytesLeft))
                    headerBytesLeft -= byteCount
                    return line
                }
                val statusLine = nextHeaderLine()
                if (!statusLine.contains(" 101 ")) {
                    throw IOException("WebSocket upgrade failed ($domainHeader$path): $statusLine")
                }

                var acceptHeader: String? = null
                while (true) {
                    val line = nextHeaderLine()
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val headerName = line.substring(0, colon).trim()
                        if (headerName.equals("Sec-WebSocket-Accept", ignoreCase = true)) {
                            acceptHeader = line.substring(colon + 1).trim()
                        }
                    }
                }

                val expectedAccept = computeExpectedAccept(wsKey)
                if (acceptHeader != expectedAccept) {
                    throw IOException("Invalid Sec-WebSocket-Accept from $domainHeader")
                }

                transportSock.soTimeout = 0
                if (!handshakeFinished.compareAndSet(false, true)) throw IOException("WebSocket handshake timed out")
                return RawWebSocketClient(transportSock, inp, out)
            } catch (e: Exception) {
                try {
                    rawSock.close()
                } catch (_: Exception) {
                }
                throw e
            } finally {
                deadline.cancel(false)
            }
        }

        internal fun verifyCertificateHostname(cert: X509Certificate, expectedHost: String): Boolean {
            val host = expectedHost.trim().trimEnd('.').lowercase()
            if (host.isEmpty()) return false
            val sans = cert.subjectAlternativeNames ?: return false
            for (entry in sans) {
                if (entry.size < 2) continue
                val type = (entry[0] as? Int) ?: continue
                if (type != 2) continue
                val pattern = (entry[1] as? String)?.trim()?.trimEnd('.')?.lowercase() ?: continue
                if (pattern == host) return true
                if (pattern.startsWith("*.") && pattern.count { it == '.' } >= 2) {
                    val suffix = pattern.substring(2)
                    val firstDot = host.indexOf('.')
                    if (firstDot > 0) {
                        val hostSuffix = host.substring(firstDot + 1)
                        if (hostSuffix == suffix) return true
                    }
                }
            }
            return false
        }

        fun computeExpectedAccept(wsKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((wsKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        fun buildFrame(
            opcode: Int,
            data: ByteArray,
            mask: Boolean = true,
            maskKeyOverride: ByteArray? = null,
        ): ByteArray {
            val length = data.size
            val b0 = (0x80 or (opcode and 0x0F)).toByte()
            val maskBit = if (mask) 0x80 else 0x00

            val headerSize = when {
                length < 126 -> 2
                length < 65536 -> 4
                else -> 10
            } + (if (mask) 4 else 0)

            val frame = ByteArray(headerSize + length)
            val buf = ByteBuffer.wrap(frame)
            buf.put(b0)
            when {
                length < 126 -> buf.put((maskBit or length).toByte())
                length < 65536 -> {
                    buf.put((maskBit or 126).toByte())
                    buf.putShort(length.toShort())
                }
                else -> {
                    buf.put((maskBit or 127).toByte())
                    buf.putLong(length.toLong())
                }
            }

            if (mask) {
                val maskKey = maskKeyOverride ?: ByteArray(4).also(secureRandom::nextBytes)
                buf.put(maskKey)
                val payloadOffset = buf.position()
                for (i in 0 until length) {
                    frame[payloadOffset + i] = (data[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            } else {
                buf.put(data)
            }
            return frame
        }

        fun readFrame(inp: DataInputStream, maxDataLength: Int = MAX_MESSAGE_LEN): WsFrame {
            val b0 = inp.readUnsignedByte()
            val b1 = inp.readUnsignedByte()
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val isMasked = (b1 and 0x80) != 0
            var length = (b1 and 0x7F).toLong()

            if (length == 126L) {
                length = inp.readUnsignedShort().toLong()
            } else if (length == 127L) {
                length = inp.readLong()
            }

            val limit = if (opcode in OP_CONT..OP_BINARY) minOf(maxDataLength, MAX_MESSAGE_LEN) else 125
            if (length < 0 || length > limit) {
                throw IOException("Invalid WebSocket frame length: $length")
            }

            val lenInt = length.toInt()
            val maskKey = if (isMasked) ByteArray(4).also(inp::readFully) else null
            val payload = ByteArray(lenInt)
            inp.readFully(payload)

            if (maskKey != null) {
                for (i in 0 until lenInt) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
            return WsFrame(opcode = opcode, payload = payload, fin = fin)
        }

        private fun readAsciiLine(inp: DataInputStream, byteLimit: Int): Pair<String, Int> {
            val sb = StringBuilder(64)
            for (byteCount in 1..byteLimit) {
                val ch = inp.read()
                if (ch < 0) throw EOFException("Unexpected EOF while reading HTTP header")
                if (ch == '\n'.code) return sb.toString() to byteCount
                if (ch != '\r'.code) sb.append(ch.toChar())
            }
            throw IOException("WebSocket response headers exceed limit")
        }
    }
}
