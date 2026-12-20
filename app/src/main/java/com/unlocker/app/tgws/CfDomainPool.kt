package com.unlocker.app.tgws

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Decodes and manages the Cloudflare Proxy domain pool from Flowseal/tg-ws-proxy,
 * including background refresh from `.github/cfproxy-domains.txt`, per-(domain, tls)
 * cooldowns, Soft Watchdog rapid-EOF rotation, and TLS-vs-port80 preference tracking.
 */
class CfDomainPool {

    private val cooldownUntilMs = ConcurrentHashMap<Pair<String, Boolean>, Long>()
    private val watchdogBanUntilMs = ConcurrentHashMap<String, Long>()
    private val rapidEofTimestamps = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val rapidEofLock = Any()
    private val tlsStallTimestamps = ArrayDeque<Long>()
    private val tlsStallLock = Any()
    private val tlsWins = AtomicInteger(0)
    private val plainWins = AtomicInteger(0)

    @Volatile
    private var plainPreferredUntilMs: Long = 0L

    @Volatile
    private var tlsStalledUntilMs: Long = 0L

    @Volatile
    private var activeDomains: List<String> = ALL_DOMAINS

    @Volatile
    var preferredDomain: String? = null
        private set

    @Volatile
    var preferredUseSocks: Boolean = false
        private set

    val currentDomains: List<String>
        get() = activeDomains

    val prefersTls: Boolean
        get() = prefersTls(System.currentTimeMillis())

    internal fun prefersTls(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (nowMs < tlsStalledUntilMs) return false
        return tlsWins.get() >= plainWins.get() || nowMs >= plainPreferredUntilMs
    }

    fun loadCachedDomains(domains: List<String>) {
        val unique = domains.distinct()
        if (unique.size in MIN_VALID_DOMAINS..MAX_VALID_DOMAINS && unique.all(::isValidDomain)) {
            activeDomains = unique
        }
    }

    fun reset() {
        cooldownUntilMs.clear()
        watchdogBanUntilMs.clear()
        synchronized(rapidEofLock) {
            rapidEofTimestamps.clear()
        }
        synchronized(tlsStallLock) {
            tlsStallTimestamps.clear()
        }
        tlsWins.set(0)
        plainWins.set(0)
        plainPreferredUntilMs = 0L
        tlsStalledUntilMs = 0L
        preferredDomain = null
        preferredUseSocks = false
    }

    fun clearCooldowns() {
        cooldownUntilMs.clear()
        watchdogBanUntilMs.clear()
        synchronized(rapidEofLock) {
            rapidEofTimestamps.clear()
        }
        synchronized(tlsStallLock) {
            tlsStallTimestamps.clear()
        }
        tlsWins.set(0)
        plainWins.set(0)
        plainPreferredUntilMs = 0L
        tlsStalledUntilMs = 0L
    }

    fun nextCandidates(customDomains: List<String>, limit: Int = 6): List<String> {
        val baseList = if (customDomains.isNotEmpty()) customDomains else activeDomains
        val now = System.currentTimeMillis()
        val live = baseList.filter { domain ->
            val watchdogBanned = (watchdogBanUntilMs[domain] ?: 0L) > now
            val tlsBlocked = (cooldownUntilMs[domain to true] ?: 0L) > now
            val plainBlocked = (cooldownUntilMs[domain to false] ?: 0L) > now
            !watchdogBanned && !(tlsBlocked && plainBlocked)
        }
        val pool = if (live.isNotEmpty()) live else baseList
        val pref = preferredDomain
        val ordered = if (customDomains.isNotEmpty()) {
            if (pref != null && pref in pool) {
                listOf(pref) + pool.filter { it != pref }
            } else {
                pool
            }
        } else {
            val shuffled = pool.shuffled()
            if (pref != null && pref in pool) {
                listOf(pref) + shuffled.filter { it != pref }
            } else {
                shuffled
            }
        }
        return ordered.take(limit)
    }

    fun isInCooldown(domain: String, secure: Boolean): Boolean {
        val now = System.currentTimeMillis()
        return (watchdogBanUntilMs[domain] ?: 0L) > now || (cooldownUntilMs[domain to secure] ?: 0L) > now
    }

    fun markFailed(domain: String, secure: Boolean) {
        cooldownUntilMs[domain to secure] = System.currentTimeMillis() + COOLDOWN_MS
        if (preferredDomain == domain) {
            preferredDomain = null
        }
    }

    fun markSuccess(
        domain: String,
        secure: Boolean,
        useSocks: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if ((watchdogBanUntilMs[domain] ?: 0L) > nowMs) {
            return
        }
        cooldownUntilMs.remove(domain to secure)
        if (secure) {
            tlsWins.incrementAndGet()
            plainPreferredUntilMs = 0L
        } else {
            val plainCount = plainWins.incrementAndGet()
            if (plainCount > tlsWins.get()) {
                plainPreferredUntilMs = nowMs + PLAIN_PREFER_TTL_MS
            }
        }
        preferredDomain = domain
        preferredUseSocks = useSocks
    }

    /**
     * Soft Watchdog: if a CF domain produces [RAPID_EOF_THRESHOLD] rapid upstream EOF closes
     * (< [RAPID_EOF_MAX_DURATION_MS]) within [RAPID_EOF_WINDOW_MS], places the domain on a 120s
     * cooldown and clears [preferredDomain] so the next sessions rotate to another domain.
     */
    fun recordUpstreamEof(
        domain: String,
        elapsedMs: Long,
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!enabled || elapsedMs >= RAPID_EOF_MAX_DURATION_MS) {
            return false
        }
        synchronized(rapidEofLock) {
            val queue = rapidEofTimestamps.getOrPut(domain) { ArrayDeque() }
            while (queue.isNotEmpty() && nowMs - queue.first() > RAPID_EOF_WINDOW_MS) {
                queue.removeFirst()
            }
            queue.addLast(nowMs)
            if (queue.size >= RAPID_EOF_THRESHOLD) {
                watchdogBanUntilMs[domain] = nowMs + WATCHDOG_COOLDOWN_MS
                cooldownUntilMs[domain to true] = nowMs + WATCHDOG_COOLDOWN_MS
                cooldownUntilMs[domain to false] = nowMs + WATCHDOG_COOLDOWN_MS
                if (preferredDomain == domain) {
                    preferredDomain = null
                }
                queue.clear()
                return true
            }
            return false
        }
    }

    /**
     * Detects ISP 16 KB TSPU stalls on CF Proxy TLS:443 (where HTTP 101 succeeds,
     * so [markSuccess] fires, and then transfer freezes around ~16 KB).
     * Returns true when this call newly switches preference to port 80.
     */
    fun recordTlsSessionClose(
        reason: String,
        bytesUp: Long,
        bytesDown: Long,
        elapsedMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (bytesDown >= TLS_HEALTHY_DOWN_BYTES) {
            synchronized(tlsStallLock) {
                tlsStallTimestamps.clear()
            }
            tlsStalledUntilMs = 0L
            return false
        }
        val isEof = reason == "client EOF" ||
            reason == "upstream EOF" ||
            reason == "upstream: SocketTimeoutException"
        val totalBytes = bytesUp + bytesDown
        val looksLike16kStall = isEof &&
            elapsedMs >= TLS_STALL_MIN_DURATION_MS &&
            totalBytes in TLS_STALL_MIN_TOTAL_BYTES..TLS_STALL_MAX_TOTAL_BYTES &&
            bytesDown <= TLS_STALL_MAX_DOWN_BYTES
        if (!looksLike16kStall) {
            return false
        }
        synchronized(tlsStallLock) {
            while (tlsStallTimestamps.isNotEmpty() && nowMs - tlsStallTimestamps.first() > TLS_STALL_WINDOW_MS) {
                tlsStallTimestamps.removeFirst()
            }
            tlsStallTimestamps.addLast(nowMs)
            if (tlsStallTimestamps.size >= TLS_STALL_THRESHOLD) {
                val wasAlreadyStalled = nowMs < tlsStalledUntilMs
                tlsStalledUntilMs = nowMs + TLS_STALL_COOLDOWN_MS
                plainPreferredUntilMs = maxOf(plainPreferredUntilMs, tlsStalledUntilMs)
                tlsStallTimestamps.clear()
                return !wasAlreadyStalled
            }
            return false
        }
    }

    fun refreshFromGitHub(
        socks: SocksEndpoint? = null,
        onUpdated: ((List<String>) -> Unit)? = null,
    ): Int {
        return try {
            val url = URL("$CFPROXY_DOMAINS_URL?t=${System.currentTimeMillis()}")
            val conn = if (socks != null) {
                val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(socks.host, socks.port))
                url.openConnection(proxy) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.setRequestProperty("User-Agent", "tg-ws-proxy")
            val text = try {
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                conn.inputStream.use { input ->
                    val contents = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (contents.size() + read > MAX_LIST_BYTES) throw IOException("Domain list exceeds limit")
                        contents.write(buffer, 0, read)
                    }
                    contents.toString(Charsets.UTF_8.name())
                }
            } finally {
                conn.disconnect()
            }
            val decoded = parseDomainList(text) ?: return 0
            activeDomains = decoded
            onUpdated?.invoke(decoded)
            decoded.size
        } catch (e: IOException) {
            com.unlocker.app.util.AppLogger.warnTg("Не удалось обновить публичный пул CF: ${e.message}")
            0
        }
    }

    companion object {
        private const val COOLDOWN_MS = 30_000L
        private const val WATCHDOG_COOLDOWN_MS = 120_000L
        internal const val PLAIN_PREFER_TTL_MS = 5 * 60_000L
        internal const val TLS_STALL_COOLDOWN_MS = 10 * 60_000L
        private const val TLS_STALL_WINDOW_MS = 60_000L
        private const val TLS_STALL_THRESHOLD = 2
        private const val TLS_STALL_MIN_DURATION_MS = 6_000L
        private const val TLS_STALL_MIN_TOTAL_BYTES = 6 * 1024L
        private const val TLS_STALL_MAX_TOTAL_BYTES = 28 * 1024L
        private const val TLS_STALL_MAX_DOWN_BYTES = 20 * 1024L
        private const val TLS_HEALTHY_DOWN_BYTES = 32 * 1024L
        private const val RAPID_EOF_MAX_DURATION_MS = 20_000L
        private const val RAPID_EOF_WINDOW_MS = 45_000L
        private const val RAPID_EOF_THRESHOLD = 4
        private const val MIN_VALID_DOMAINS = 3
        private const val MAX_VALID_DOMAINS = 2048
        private const val MAX_LIST_BYTES = 256 * 1024
        private const val CFPROXY_DOMAINS_URL =
            "https://raw.githubusercontent.com/Flowseal/tg-ws-proxy/main/.github/cfproxy-domains.txt"

        private val ENCODED_DOMAINS = listOf(
            "virkgj.com",
            "vmmzovy.com",
            "mkuosckvso.com",
            "zaewayzmplad.com",
            "twdmbzcm.com",
            "awzwsldi.com",
            "clngqrflngqin.com",
            "tjacxbqtj.com",
            "bxaxtxmrw.com",
            "dmohrsgmohcrwb.com",
            "vwbmtmoi.com",
            "khgrre.com",
            "ulihssf.com",
            "tmhqsdqmfpmk.com",
            "xwuwoqbm.com",
            "orgcnunpj.com",
            "zhkuldz.com",
            "zypoljnslxa.com",
            "efabnxaowuzs.com",
            "zaftuzsftqdq.com",
        )

        val ALL_DOMAINS: List<String> = ENCODED_DOMAINS.map(::decodeDomain)

        internal fun parseDomainList(text: String): List<String>? {
            val domains = LinkedHashSet<String>()
            for (line in text.lineSequence()) {
                val entry = line.trim()
                if (entry.isEmpty() || entry.startsWith("#")) continue
                val domain = decodeDomain(entry).lowercase()
                if (!isValidDomain(domain)) return null
                domains.add(domain)
                if (domains.size > MAX_VALID_DOMAINS) return null
            }
            return domains.toList().takeIf { it.size >= MIN_VALID_DOMAINS }
        }

        fun decodeDomain(encoded: String): String {
            if (!encoded.endsWith(".com")) return encoded
            val prefix = encoded.dropLast(4)
            val shift = prefix.count { it.isLetter() }
            val decoded = prefix.map { ch ->
                when (ch) {
                    in 'a'..'z' -> ('a'.code + ((ch.code - 'a'.code - shift).mod(26))).toChar()
                    in 'A'..'Z' -> ('A'.code + ((ch.code - 'A'.code - shift).mod(26))).toChar()
                    else -> ch
                }
            }.joinToString("")
            return "$decoded.co.uk"
        }

        fun coerceDomainList(raw: String): List<String> {
            val items = raw.replace(',', ' ').replace(';', ' ').split(Regex("\\s+"))
            val seen = LinkedHashSet<String>()
            val out = mutableListOf<String>()
            for (entry in items) {
                val clean = entry.trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .removePrefix("wss://")
                    .removePrefix("ws://")
                    .substringBefore('/')
                    .trimEnd('.')
                    .lowercase()
                if (clean.isEmpty() || !isValidDomain(clean)) continue
                if (seen.add(clean)) {
                    out.add(clean)
                }
            }
            return out
        }

        fun isValidDomain(domain: String): Boolean {
            if (domain.isEmpty() || domain.length > 253) return false
            if (domain.startsWith('.') || domain.endsWith('.')) return false
            val labels = domain.split('.')
            if (labels.size < 2) return false
            for (label in labels) {
                if (label.isEmpty() || label.length > 63) return false
                if (label.first() == '-' || label.last() == '-') return false
                if (!label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) return false
            }
            val tld = labels.last()
            return tld.length >= 2 && tld.any { it.isLetter() }
        }
    }
}
