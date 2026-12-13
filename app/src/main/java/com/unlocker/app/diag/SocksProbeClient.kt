package com.unlocker.app.diag

import com.unlocker.app.tgws.RawWebSocketClient
import com.unlocker.app.tgws.SocksEndpoint
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.cert.CertificateException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class ProbeStatus(val code: String) {
    OK("OK"),
    SSL("SSL"),
    LIKELY_BLOCKED("16K_BLK"),
    TIMEOUT("TIMEOUT"),
    ERROR("ERR"),
    UNSUP("UNSUP"),
}

enum class ProbeCheckType(val label: String) {
    TLS_1_2("TLS1.2"),
    TLS_1_3("TLS1.3"),
    HTTP_GET_BODY("GET"),
    DPI_16K_RANGE("DPI16K"),
}

data class ProbeOutcome(
    val status: ProbeStatus,
    val httpCode: Int = 0,
    val bodyBytes: Int = 0,
    val latencyMs: Long = 0L,
    val detail: String = "",
)

object SocksProbeClient {
    private val sslSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory

    fun probeHttps(
        host: String,
        path: String = "/",
        checkType: ProbeCheckType = ProbeCheckType.TLS_1_3,
        socks: SocksEndpoint? = null,
        timeoutMs: Int = 3500,
    ): ProbeOutcome {
        val startedNs = System.nanoTime()
        var rawSock: Socket? = null
        var sslSock: SSLSocket? = null
        var totalBodyBytes = 0
        var parsedHttpCode = 0

        try {
            rawSock = RawWebSocketClient.openTcpViaOptionalSocks(host, 443, socks, timeoutMs)
            rawSock.soTimeout = timeoutMs

            sslSock = sslSocketFactory.createSocket(rawSock, host, 443, true) as SSLSocket
            sslSock.tcpNoDelay = true
            val params = sslSock.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            params.serverNames = listOf(SNIHostName(host))
            sslSock.sslParameters = params

            when (checkType) {
                ProbeCheckType.TLS_1_2 -> {
                    try {
                        sslSock.enabledProtocols = arrayOf("TLSv1.2")
                    } catch (_: IllegalArgumentException) {
                        return ProbeOutcome(ProbeStatus.UNSUP, detail = "TLS 1.2 unsupported")
                    }
                }
                ProbeCheckType.TLS_1_3 -> {
                    try {
                        sslSock.enabledProtocols = arrayOf("TLSv1.3")
                    } catch (_: IllegalArgumentException) {
                        return ProbeOutcome(ProbeStatus.UNSUP, detail = "TLS 1.3 unsupported")
                    }
                }
                ProbeCheckType.HTTP_GET_BODY,
                ProbeCheckType.DPI_16K_RANGE -> Unit
            }

            sslSock.startHandshake()

            val method = when (checkType) {
                ProbeCheckType.TLS_1_2, ProbeCheckType.TLS_1_3 -> "HEAD"
                ProbeCheckType.HTTP_GET_BODY, ProbeCheckType.DPI_16K_RANGE -> "GET"
            }

            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $host\r\n")
                append("User-Agent: Mozilla/5.0 (Linux; Android 14) Unlocker/1.0\r\n")
                append("Accept: */*\r\n")
                if (checkType == ProbeCheckType.DPI_16K_RANGE) {
                    append("Range: bytes=0-65535\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            val out = sslSock.outputStream
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val inp = DataInputStream(BufferedInputStream(sslSock.inputStream, 32 * 1024))
            val statusLine = readAsciiLine(inp)
            parsedHttpCode = parseStatusCode(statusLine)

            var contentLength = -1
            var isChunked = false
            while (true) {
                val line = readAsciiLine(inp)
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    if (name.equals("Content-Length", ignoreCase = true)) {
                        contentLength = value.toIntOrNull() ?: -1
                    } else if (name.equals("Transfer-Encoding", ignoreCase = true) &&
                        value.contains("chunked", ignoreCase = true)
                    ) {
                        isChunked = true
                    }
                }
            }

            if (checkType == ProbeCheckType.HTTP_GET_BODY || checkType == ProbeCheckType.DPI_16K_RANGE) {
                val targetLimit = if (checkType == ProbeCheckType.DPI_16K_RANGE) 65_536 else 32_768
                val buf = ByteArray(8192)
                while (totalBodyBytes < targetLimit) {
                    val toRead = if (contentLength > 0 && checkType == ProbeCheckType.HTTP_GET_BODY) {
                        minOf(buf.size, contentLength - totalBodyBytes)
                    } else {
                        buf.size
                    }
                    if (toRead <= 0) break
                    val n = inp.read(buf, 0, toRead)
                    if (n < 0) break
                    totalBodyBytes += n
                    if (!isChunked && contentLength > 0 && totalBodyBytes >= contentLength) break
                }
            }

            val elapsedMs = elapsedMs(startedNs)

            if (checkType == ProbeCheckType.HTTP_GET_BODY) {
                if (parsedHttpCode !in 200..399 || totalBodyBytes < 1024) {
                    return ProbeOutcome(
                        status = ProbeStatus.ERROR,
                        httpCode = parsedHttpCode,
                        bodyBytes = totalBodyBytes,
                        latencyMs = elapsedMs,
                        detail = "HTTP $parsedHttpCode (${totalBodyBytes}B)",
                    )
                }
            } else if (checkType == ProbeCheckType.DPI_16K_RANGE) {
                val expectedMin = if (contentLength in 1..32767) contentLength else 24_576
                if (parsedHttpCode !in 200..399 || totalBodyBytes < expectedMin) {
                    return ProbeOutcome(
                        status = ProbeStatus.LIKELY_BLOCKED,
                        httpCode = parsedHttpCode,
                        bodyBytes = totalBodyBytes,
                        latencyMs = elapsedMs,
                        detail = "Stalled at ${totalBodyBytes}B (HTTP $parsedHttpCode)",
                    )
                }
            } else if (parsedHttpCode <= 0) {
                return ProbeOutcome(
                    status = ProbeStatus.ERROR,
                    latencyMs = elapsedMs,
                    detail = "Empty HTTP status",
                )
            }

            return ProbeOutcome(
                status = ProbeStatus.OK,
                httpCode = parsedHttpCode,
                bodyBytes = totalBodyBytes,
                latencyMs = elapsedMs,
                detail = "HTTP $parsedHttpCode (${elapsedMs}ms)",
            )
        } catch (e: SSLPeerUnverifiedException) {
            return ProbeOutcome(ProbeStatus.SSL, latencyMs = elapsedMs(startedNs), detail = e.message ?: "SSL mismatch")
        } catch (e: SSLHandshakeException) {
            val isCert = e.cause is CertificateException ||
                (e.message?.contains("cert", ignoreCase = true) == true) ||
                (e.message?.contains("trust", ignoreCase = true) == true)
            val status = if (isCert) ProbeStatus.SSL else ProbeStatus.ERROR
            return ProbeOutcome(status, latencyMs = elapsedMs(startedNs), detail = e.message ?: "TLS handshake failed")
        } catch (e: SocketTimeoutException) {
            val elapsed = elapsedMs(startedNs)
            val status = if (checkType == ProbeCheckType.DPI_16K_RANGE && totalBodyBytes in 1..24576) {
                ProbeStatus.LIKELY_BLOCKED
            } else {
                ProbeStatus.TIMEOUT
            }
            return ProbeOutcome(
                status = status,
                httpCode = parsedHttpCode,
                bodyBytes = totalBodyBytes,
                latencyMs = elapsed,
                detail = "Timeout after ${elapsed}ms (${totalBodyBytes}B)",
            )
        } catch (e: Exception) {
            val elapsed = elapsedMs(startedNs)
            val msg = e.message ?: e.javaClass.simpleName
            val status = if (checkType == ProbeCheckType.DPI_16K_RANGE && totalBodyBytes in 1..24576) {
                ProbeStatus.LIKELY_BLOCKED
            } else {
                ProbeStatus.ERROR
            }
            return ProbeOutcome(
                status = status,
                httpCode = parsedHttpCode,
                bodyBytes = totalBodyBytes,
                latencyMs = elapsed,
                detail = msg,
            )
        } finally {
            try {
                sslSock?.close()
            } catch (_: Exception) {
            }
            try {
                rawSock?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun elapsedMs(startedNs: Long): Long = (System.nanoTime() - startedNs) / 1_000_000L

    private fun parseStatusCode(statusLine: String): Int {
        val parts = statusLine.split(' ')
        return if (parts.size >= 2) parts[1].toIntOrNull() ?: 0 else 0
    }

    private fun readAsciiLine(inp: DataInputStream): String {
        val sb = StringBuilder(64)
        while (true) {
            val ch = inp.read()
            if (ch < 0) throw EOFException("Unexpected EOF")
            if (ch == '\n'.code) break
            if (ch != '\r'.code) sb.append(ch.toChar())
            if (sb.length > 8192) throw IOException("Header line too long")
        }
        return sb.toString()
    }
}
