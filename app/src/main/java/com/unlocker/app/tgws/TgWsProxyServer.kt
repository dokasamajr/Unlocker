package com.unlocker.app.tgws

import com.unlocker.app.data.TgChannelMode
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class TgProxyStats(
    val running: Boolean = false,
    val activeSessions: Int = 0,
    val directWsSessions: Int = 0,
    val workerSessions: Int = 0,
    val cfProxySessions: Int = 0,
    val lastActiveChannel: String = "Ожидание подключения Telegram…",
    val lastMediaChannel: String = "",
    val bytesUp: Long = 0L,
    val bytesDown: Long = 0L,
)

class TgWsProxyServer(
    val listenPort: Int = 1443,
    val secretHex: String,
    private val dcRedirectsProvider: () -> Map<Int, String> = { MtProtoConstants.DEFAULT_DC_REDIRECTS },
    private val workerDomainsProvider: () -> List<String> = { emptyList() },
    private val customCfDomainsProvider: () -> List<String> = { emptyList() },
    private val enablePublicCfPoolProvider: () -> Boolean = { false },
    private val allowPlainWebSocketProvider: () -> Boolean = { false },
    private val preferPlainOnlyProvider: () -> Boolean = { false },
    private val channelModeProvider: () -> TgChannelMode = { TgChannelMode.AUTO },
    private val mediaViaCfOrWorkerProvider: () -> Boolean = { true },
    private val socksEndpointProvider: () -> SocksEndpoint? = { null },
    private val softWatchdogProvider: () -> Boolean = { true },
    private val cachedCfDomains: List<String> = emptyList(),
    private val cachedCfUpdatedAtMs: Long = 0L,
    private val onDomainsRefreshed: (List<String>) -> Unit = {},
    private val onWatchdogNotice: (String) -> Unit = {},
) {
    private val secretBytes = MtProtoCrypto.hexToBytes(secretHex)
    private var serverScope: CoroutineScope? = null
    @Volatile
    private var serverSocket: ServerSocket? = null
    private val clientSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val sessionPermits = Semaphore(128)

    private val activeCount = AtomicInteger(0)
    private val directWsCount = AtomicInteger(0)
    private val workerCount = AtomicInteger(0)
    private val cfProxyCount = AtomicInteger(0)
    private val bytesUpCounter = AtomicLong(0L)
    private val bytesDownCounter = AtomicLong(0L)

    @Volatile
    private var lastChannel: String = DEFAULT_CHANNEL_LABEL
    @Volatile
    private var lastMediaChannel: String = ""

    private val _stats = MutableStateFlow(TgProxyStats())
    val stats: StateFlow<TgProxyStats> = _stats.asStateFlow()

    private enum class WsConnectMode(val label: String) {
        DIRECT_NORMAL("direct"),
        DIRECT_FRONTED("direct+fronting"),
        SOCKS_NORMAL("byedpi"),
        SOCKS_FRONTED("byedpi+fronting"),
    }

    @Volatile
    private var preferredWsMode: WsConnectMode = WsConnectMode.DIRECT_NORMAL

    private data class PooledWs(val ws: RawWebSocketClient, val createdAtMs: Long, val modeLabel: String)
    private val wsPool = ConcurrentHashMap<Pair<Int, Boolean>, ConcurrentLinkedDeque<PooledWs>>()
    private val wsIpCooldownUntilMs = ConcurrentHashMap<Pair<String, Boolean>, Long>()
    private val wsIpLastSuccessMs = ConcurrentHashMap<Pair<String, Boolean>, Long>()
    private val wsIpConsecutiveFails = ConcurrentHashMap<Pair<String, Boolean>, Int>()
    private val directDialSemaphore = Semaphore(6)
    private val cfDomainPool = CfDomainPool().apply {
        loadCachedDomains(cachedCfDomains)
    }
    private val workerCooldownUntilMs = ConcurrentHashMap<Pair<String, Boolean>, Long>()
    private val workerFailures = ConcurrentHashMap<Pair<String, Boolean>, Int>()
    private val workerZeroByteFailures = ConcurrentHashMap<Pair<String, Boolean>, Int>()
    private val directMediaCooldownUntilMs = ConcurrentHashMap<Int, Long>()
    private val directMediaFailTimestamps = ConcurrentHashMap<Int, ArrayDeque<Long>>()
    private val directMediaLock = Any()
    private val tcpBackoffUntilMs = ConcurrentHashMap<Int, Long>()
    private val tcpFailures = ConcurrentHashMap<Int, Int>()
    private val lastSecretWarnMs = AtomicLong(0L)

    fun start(): Boolean {
        if (serverSocket != null) return true
        return try {
            val srv = bindServerSocketWithRetry()
            serverSocket = srv

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            serverScope = scope
            lastChannel = DEFAULT_CHANNEL_LABEL
            lastMediaChannel = ""
            publishStats(running = true)

            AppLogger.infoTg("TG WS Proxy запущен на 127.0.0.1:$listenPort")
            warmupAndRefresh(scope)

            scope.launch {
                acceptLoop(srv, this)
            }
            true
        } catch (e: Exception) {
            AppLogger.errorTg("Не удалось запустить TG WS Proxy на порту $listenPort", e)
            stop()
            false
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        for (sock in clientSockets) {
            try {
                sock.close()
            } catch (_: Exception) {
            }
        }
        clientSockets.clear()

        drainWsPool()
        wsIpCooldownUntilMs.clear()
        wsIpLastSuccessMs.clear()
        wsIpConsecutiveFails.clear()
        cfDomainPool.reset()
        workerCooldownUntilMs.clear()
        workerFailures.clear()
        workerZeroByteFailures.clear()
        directMediaCooldownUntilMs.clear()
        synchronized(directMediaLock) {
            directMediaFailTimestamps.clear()
        }

        serverScope?.cancel()
        serverScope = null
        publishStats(running = false)
        AppLogger.infoTg("TG WS Proxy остановлен")
    }

    fun onNetworkChanged(reason: String) {
        resetPoolsAndCooldowns()
        AppLogger.infoTg("Сеть обновлена ($reason) — сброшены пул и паузы каналов")
    }

    fun resetPoolsAndCooldowns() {
        drainWsPool()
        wsIpCooldownUntilMs.clear()
        wsIpConsecutiveFails.clear()
        workerCooldownUntilMs.clear()
        workerFailures.clear()
        workerZeroByteFailures.clear()
        directMediaCooldownUntilMs.clear()
        synchronized(directMediaLock) {
            directMediaFailTimestamps.clear()
        }
        tcpBackoffUntilMs.clear()
        tcpFailures.clear()
        cfDomainPool.clearCooldowns()
    }

    private fun bindServerSocketWithRetry(maxAttempts: Int = 5, delayMs: Long = 100L): ServerSocket {
        val bindAddr = InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort)
        var lastErr: BindException? = null
        repeat(maxAttempts) { attempt ->
            val srv = ServerSocket()
            try {
                srv.reuseAddress = true
                srv.bind(bindAddr, 128)
                return srv
            } catch (e: BindException) {
                runCatching { srv.close() }
                lastErr = e
                if (attempt < maxAttempts - 1) {
                    Thread.sleep(delayMs)
                }
            } catch (e: Exception) {
                runCatching { srv.close() }
                throw e
            }
        }
        throw lastErr ?: BindException("Address already in use: 127.0.0.1:$listenPort")
    }

    fun forceRefreshCfDomains(): Int {
        if (!enablePublicCfPoolProvider()) return 0
        val count = cfDomainPool.refreshFromGitHub(socksEndpointProvider(), onDomainsRefreshed)
        if (count > 0) {
            AppLogger.infoTg("Список CF-доменов обновлён с GitHub ($count доменов)")
        }
        return count
    }

    private fun drainWsPool() {
        for (deque in wsPool.values) {
            while (true) {
                val item = deque.pollFirst() ?: break
                item.ws.close()
            }
        }
        wsPool.clear()
    }

    private fun recordActiveChannel(isMedia: Boolean, label: String) {
        if (isMedia) {
            lastMediaChannel = label
            if (lastChannel == DEFAULT_CHANNEL_LABEL) {
                lastChannel = label
            }
        } else {
            lastChannel = label
        }
    }

    private fun warmupAndRefresh(scope: CoroutineScope) {
        val ageMs = System.currentTimeMillis() - cachedCfUpdatedAtMs
        if (enablePublicCfPoolProvider() && customCfDomainsProvider().isEmpty() &&
            (cachedCfDomains.isEmpty() || ageMs > CF_CACHE_TTL_MS)
        ) {
            scope.launch {
                val updated = cfDomainPool.refreshFromGitHub(socksEndpointProvider(), onDomainsRefreshed)
                if (updated > 0) {
                    AppLogger.infoTg("Обновлён список CF-доменов с GitHub ($updated доменов)")
                }
            }
        }

        val mode = channelModeProvider()
        if (mode == TgChannelMode.DIRECT_FRONTING) {
            preferredWsMode = if (socksEndpointProvider() != null) {
                WsConnectMode.SOCKS_FRONTED
            } else {
                WsConnectMode.DIRECT_FRONTED
            }
        }
        if (mode == TgChannelMode.AUTO || mode == TgChannelMode.DIRECT_FRONTING) {
            val redirects = dcRedirectsProvider()
            for ((dc, targetIp) in redirects) {
                scope.launch {
                    refillBucket(dc = dc, isMedia = false, candidateIps = listOf(targetIp), desired = 2)
                }
            }
        }
    }

    internal fun isDirectWsIpInCooldown(
        targetIp: String,
        isMedia: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = nowMs < (wsIpCooldownUntilMs[targetIp to isMedia] ?: 0L)

    internal fun recordDirectWsIpSuccess(
        targetIp: String,
        isMedia: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val key = targetIp to isMedia
        wsIpLastSuccessMs[key] = nowMs
        wsIpConsecutiveFails.remove(key)
        wsIpCooldownUntilMs.remove(key)
    }

    internal fun recordDirectWsIpFailure(
        targetIp: String,
        isMedia: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val key = targetIp to isMedia
        val lastSuccess = wsIpLastSuccessMs[key] ?: 0L
        val fails = wsIpConsecutiveFails.merge(key, 1, Int::plus) ?: 1
        if (nowMs - lastSuccess > DIRECT_RECENT_SUCCESS_GRACE_MS && fails >= 2) {
            wsIpCooldownUntilMs[key] = nowMs + directWsBackoffMs(fails)
        }
    }

    private fun connectTelegramWs(
        candidateIps: List<String>,
        domains: List<String>,
        path: String,
        logFailures: Boolean,
        preferFronting: Boolean = false,
        isMedia: Boolean = false,
    ): Pair<RawWebSocketClient, String>? {
        val socks = socksEndpointProvider()
        val frontMode = if (socks != null && preferredWsMode == WsConnectMode.SOCKS_FRONTED) {
            WsConnectMode.SOCKS_FRONTED
        } else {
            WsConnectMode.DIRECT_FRONTED
        }
        val leadMode = if (preferFronting) frontMode else preferredWsMode
        val orderedModes = buildList {
            add(leadMode)
            for (m in WsConnectMode.entries) {
                if (m != leadMode) add(m)
            }
        }.filter { mode ->
            when (mode) {
                WsConnectMode.SOCKS_NORMAL, WsConnectMode.SOCKS_FRONTED -> socks != null
                else -> true
            }
        }

        val now = System.currentTimeMillis()
        val errors = mutableListOf<String>()

        for (targetIp in candidateIps) {
            if (serverSocket == null) return null
            if (isDirectWsIpInCooldown(targetIp, isMedia, now)) continue

            var ipConnected = false
            directDialSemaphore.acquire()
            try {
                for (domain in domains) {
                    if (serverSocket == null) return null
                    for (mode in orderedModes) {
                        if (serverSocket == null) return null
                        val fronted = mode == WsConnectMode.DIRECT_FRONTED || mode == WsConnectMode.SOCKS_FRONTED
                        val useSocks = if (mode == WsConnectMode.SOCKS_NORMAL || mode == WsConnectMode.SOCKS_FRONTED) {
                            socks
                        } else {
                            null
                        }
                        val sniHost = if (fronted) FRONTING_SNI else domain
                        val verifyHost = if (fronted) "telegram.org" else domain
                        try {
                            val ws = RawWebSocketClient.connect(
                                connectHost = targetIp,
                                domainHeader = domain,
                                path = path,
                                sniHost = sniHost,
                                verifyHostname = verifyHost,
                                socks = useSocks,
                                timeoutMs = 3500,
                                secure = true,
                            )
                            preferredWsMode = mode
                            recordDirectWsIpSuccess(targetIp, isMedia)
                            ipConnected = true
                            return ws to "${mode.label}@$targetIp"
                        } catch (e: Exception) {
                            val shortMsg = (e.message ?: "").take(50)
                            errors.add("$targetIp/${mode.label}=${e.javaClass.simpleName}($shortMsg)")
                        }
                    }
                }
            } finally {
                directDialSemaphore.release()
            }
            if (!ipConnected && serverSocket != null) {
                recordDirectWsIpFailure(targetIp, isMedia)
            }
        }

        if (logFailures && errors.isNotEmpty()) {
            AppLogger.warnTg("Direct WS недоступен для $candidateIps (${errors.take(4).joinToString("; ")})")
        }
        return null
    }

    private fun refillBucket(dc: Int, isMedia: Boolean, candidateIps: List<String>, desired: Int = 2) {
        val key = dc to isMedia
        val deque = wsPool.getOrPut(key) { ConcurrentLinkedDeque() }
        val now = System.currentTimeMillis()
        val it = deque.iterator()
        while (it.hasNext()) {
            val item = it.next()
            if (now - item.createdAtMs > POOL_MAX_AGE_MS || !item.ws.isHealthyForPool()) {
                it.remove()
                item.ws.close()
            }
        }
        val needed = desired - deque.size
        if (needed <= 0) return

        val domains = MtProtoConstants.wsDomains(dc, isMedia)
        repeat(needed) {
            val res = connectTelegramWs(candidateIps, domains, "/apiws", logFailures = false, isMedia = isMedia)
            if (res != null) {
                deque.offerLast(PooledWs(res.first, System.currentTimeMillis(), res.second))
            } else {
                return
            }
        }
    }

    private fun pollOrConnectDirectWs(
        dc: Int,
        isMedia: Boolean,
        isTestDc: Boolean,
        preferFronting: Boolean,
    ): Pair<RawWebSocketClient, String>? {
        val redirects = dcRedirectsProvider()
        val redirectIp = redirects[dc] ?: if (dc == 203) redirects[2] else null
        if (redirectIp == null) return null
        val candidateIps = listOf(redirectIp)

        val path = if (isTestDc) "/apiws_test" else "/apiws"
        if (!isTestDc) {
            val key = dc to isMedia
            val deque = wsPool[key]
            val now = System.currentTimeMillis()
            while (deque != null) {
                val item = deque.pollFirst() ?: break
                if (now - item.createdAtMs <= POOL_MAX_AGE_MS && item.ws.isHealthyForPool()) {
                    serverScope?.launch { refillBucket(dc, isMedia, candidateIps) }
                    return item.ws to "${item.modeLabel} pool"
                } else {
                    item.ws.close()
                }
            }
        }

        return connectTelegramWs(
            candidateIps = candidateIps,
            domains = MtProtoConstants.wsDomains(dc, isMedia),
            path = path,
            logFailures = true,
            preferFronting = preferFronting,
            isMedia = isMedia,
        )
    }

    private suspend fun acceptLoop(srv: ServerSocket, scope: CoroutineScope) {
        while (scope.isActive && !srv.isClosed) {
            val client = try {
                srv.accept()
            } catch (_: Exception) {
                if (srv.isClosed) break else continue
            }
            if (!scope.isActive || !sessionPermits.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            clientSockets.add(client)
            scope.launch { handleClient(client) }.invokeOnCompletion {
                clientSockets.remove(client)
                runCatching { client.close() }
                sessionPermits.release()
            }
        }
    }

    private suspend fun handleClient(client: Socket) {
        activeCount.incrementAndGet()
        publishStats(running = true)
        try {
            client.tcpNoDelay = true
            client.keepAlive = true
            val inp = DataInputStream(client.getInputStream())
            val out = client.getOutputStream()

            val handshake = ByteArray(MtProtoConstants.HANDSHAKE_LEN)
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var received = 0
                while (received < handshake.size) {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) throw SocketTimeoutException("MTProto handshake timed out")
                    client.soTimeout = TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1).toInt()
                    val read = inp.read(handshake, received, handshake.size - received)
                    if (read < 0) return
                    received += read
                }
            } catch (_: Exception) {
                return
            }
            client.soTimeout = 0

            val parsed = MtProtoCrypto.tryHandshake(handshake, secretBytes)
            if (parsed == null) {
                val now = System.currentTimeMillis()
                val prev = lastSecretWarnMs.get()
                if (now - prev > 5_000L && lastSecretWarnMs.compareAndSet(prev, now)) {
                    AppLogger.warnTg("Отклонён handshake (неверный секрет). Удалите старый прокси в Telegram и нажмите «Подключить в Telegram».")
                }
                return
            }

            val dc = parsed.dcId
            val dcIdx = (if (parsed.isMedia) -dc else dc).toShort()
            val mediaLabel = if (parsed.isMedia) " media" else ""
            val sessionTag = "DC$dc$mediaLabel"
            val relayInit = MtProtoCrypto.generateRelayInit(parsed.protoTagBytes, dcIdx)
            val ctx = MtProtoCrypto.buildCryptoCtx(parsed.clientDecPrekeyAndIv, secretBytes, relayInit)

            val mode = channelModeProvider()
            val workers = workerDomainsProvider()
            val customCf = customCfDomainsProvider()
            val canCfProxy = (customCf.isNotEmpty() || enablePublicCfPoolProvider()) && !parsed.isTestDc
            val directMediaStalled = parsed.isMedia && (directMediaCooldownUntilMs[dc] ?: 0L) > System.currentTimeMillis()
            val routeMediaBeforeDirect = shouldRouteMediaBeforeDirectWs(
                mediaViaCfOrWorker = mediaViaCfOrWorkerProvider(),
                isMedia = parsed.isMedia,
                isTestDc = parsed.isTestDc,
                hasCustomWorker = workers.isNotEmpty(),
                canCfProxy = canCfProxy,
                directMediaStalled = directMediaStalled,
            )

            if (mode == TgChannelMode.CF_PROXY && !parsed.isTestDc) {
                if (canCfProxy && tryCfProxyFallback(client, inp, out, relayInit, ctx, parsed, customCf, sessionTag)) return
                if (workers.isNotEmpty() && tryCloudflareWorker(client, inp, out, relayInit, ctx, parsed, workers, sessionTag)) return
                tryTcpFallback(client, inp, out, relayInit, ctx, dc, mediaLabel)
                return
            }

            if (mode == TgChannelMode.CF_WORKER && !parsed.isTestDc) {
                if (workers.isNotEmpty() && tryCloudflareWorker(client, inp, out, relayInit, ctx, parsed, workers, sessionTag)) return
                if (canCfProxy && tryCfProxyFallback(client, inp, out, relayInit, ctx, parsed, customCf, sessionTag)) return
                val directRes = pollOrConnectDirectWs(dc, parsed.isMedia, parsed.isTestDc, preferFronting = false)
                if (directRes != null) {
                    val (directWs, modeLabel) = directRes
                    directWsCount.incrementAndGet()
                    recordActiveChannel(parsed.isMedia, "Direct WS ($modeLabel)")
                    publishStats(running = true)
                    AppLogger.infoTg("$sessionTag → Direct WS ($modeLabel)")
                    val splitter = MsgSplitter(parsed.protoInt)
                    directWs.use { ws ->
                        ws.sendBinary(relayInit)
                        bridgeWs(client, inp, out, ws, ctx, splitter, sessionTag, cfDomainBase = null, dc = dc, isMedia = parsed.isMedia)
                    }
                    return
                }
                tryTcpFallback(client, inp, out, relayInit, ctx, dc, mediaLabel)
                return
            }

            // AUTO or DIRECT_FRONTING:
            // When media acceleration is enabled (or Direct WS media stalled), route media through Worker / CF first if allowed by privacy mode.
            var triedWorkers = false
            var triedCfProxy = false
            if (routeMediaBeforeDirect) {
                if (workers.isNotEmpty()) {
                    triedWorkers = true
                    if (tryCloudflareWorker(client, inp, out, relayInit, ctx, parsed, workers, sessionTag)) return
                }
                if (canCfProxy) {
                    triedCfProxy = true
                    if (tryCfProxyFallback(client, inp, out, relayInit, ctx, parsed, customCf, sessionTag)) return
                }
            }

            val directRes = pollOrConnectDirectWs(
                dc = dc,
                isMedia = parsed.isMedia,
                isTestDc = parsed.isTestDc,
                preferFronting = (mode == TgChannelMode.DIRECT_FRONTING),
            )
            if (directRes != null) {
                val (directWs, modeLabel) = directRes
                directWsCount.incrementAndGet()
                recordActiveChannel(parsed.isMedia, "Direct WS ($modeLabel)")
                publishStats(running = true)
                AppLogger.infoTg("$sessionTag → Direct WS ($modeLabel)")
                val splitter = MsgSplitter(parsed.protoInt)
                directWs.use { ws ->
                    ws.sendBinary(relayInit)
                    bridgeWs(client, inp, out, ws, ctx, splitter, sessionTag, cfDomainBase = null, dc = dc, isMedia = parsed.isMedia)
                }
                return
            }

            if (!triedWorkers && workers.isNotEmpty() && !parsed.isTestDc) {
                if (tryCloudflareWorker(client, inp, out, relayInit, ctx, parsed, workers, sessionTag)) return
            }

            if (!triedCfProxy && canCfProxy) {
                if (tryCfProxyFallback(client, inp, out, relayInit, ctx, parsed, customCf, sessionTag)) return
            }

            tryTcpFallback(client, inp, out, relayInit, ctx, dc, mediaLabel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.warnTg("Сессия закрыта: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            activeCount.decrementAndGet()
            publishStats(running = serverSocket != null)
        }
    }

    private suspend fun tryCloudflareWorker(
        client: Socket,
        inp: DataInputStream,
        out: java.io.OutputStream,
        relayInit: ByteArray,
        ctx: CryptoCtx,
        parsed: HandshakeResult,
        workerDomains: List<String>,
        sessionTag: String,
    ): Boolean {
        val dc = parsed.dcId
        val dstIp = MtProtoConstants.DC_DEFAULT_IPS[dc] ?: return false
        val encodedDst = URLEncoder.encode(dstIp, "UTF-8")
        val path = "/apiws?dst=$encodedDst&dc=$dc"

        val allowPlain = allowPlainWebSocketProvider()
        val disableSecure = allowPlain && preferPlainOnlyProvider()
        val socks = socksEndpointProvider()
        val transportModes = buildList {
            if (!disableSecure && socks != null) add(true to socks)
            if (!disableSecure) add(true to null)
            if (allowPlain) {
                add(false to null)
                if (socks != null) add(false to socks)
            }
        }

        val now = System.currentTimeMillis()
        val errors = mutableListOf<String>()

        for (workerHost in workerDomains) {
            currentCoroutineContext().ensureActive()
            for ((secure, useSocks) in transportModes) {
                currentCoroutineContext().ensureActive()
                val cooldownKey = workerHost to secure
                if (useSocks == null && (workerCooldownUntilMs[cooldownKey] ?: 0L) > now) continue
                val ws = try {
                    RawWebSocketClient.connect(
                        connectHost = workerHost,
                        domainHeader = workerHost,
                        path = path,
                        sniHost = workerHost,
                        verifyHostname = workerHost,
                        socks = useSocks,
                        timeoutMs = WORKER_CONNECT_TIMEOUT_MS,
                        secure = secure,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (useSocks == null) {
                        val fails = workerFailures.merge(cooldownKey, 1, Int::plus) ?: 1
                        workerCooldownUntilMs[cooldownKey] = System.currentTimeMillis() + workerBackoffMs(fails)
                    }
                    val portTag = "${if (secure) "443" else "80"}${if (useSocks != null) "+dpi" else ""}"
                    errors.add("$workerHost[$portTag]=${e.javaClass.simpleName}(${(e.message ?: "").take(60)})")
                    continue
                }

                workerCooldownUntilMs.remove(cooldownKey)
                workerFailures.remove(cooldownKey)
                workerCount.incrementAndGet()
                val port = if (secure) 443 else 80
                val via = if (useSocks != null) " +ByeDPI" else ""
                val transport = if (secure) "WSS" else "WS"
                recordActiveChannel(parsed.isMedia, "CF Worker $transport ($workerHost:$port$via)")
                publishStats(running = true)
                AppLogger.infoTg("$sessionTag → CF Worker ($workerHost:$port$via)")
                ws.use {
                    it.sendBinary(relayInit)
                    bridgeWs(
                        client,
                        inp,
                        out,
                        it,
                        ctx,
                        splitter = null,
                        sessionTag = sessionTag,
                        cfDomainBase = null,
                        dc = dc,
                        isMedia = parsed.isMedia,
                        workerHost = workerHost,
                        workerSecure = secure,
                    )
                }
                return true
            }
        }
        if (errors.isNotEmpty()) {
            AppLogger.warnTg("CF Worker для $sessionTag не прошёл: ${errors.take(4).joinToString("; ")}")
        }
        return false
    }

    private suspend fun tryCfProxyFallback(
        client: Socket,
        inp: DataInputStream,
        out: java.io.OutputStream,
        relayInit: ByteArray,
        ctx: CryptoCtx,
        parsed: HandshakeResult,
        customDomains: List<String>,
        sessionTag: String,
    ): Boolean {
        val dc = parsed.dcId
        val mappedDc = if (dc == 203) 2 else dc
        val allowPlain = allowPlainWebSocketProvider()
        val disableSecure = allowPlain && preferPlainOnlyProvider()
        val socks = socksEndpointProvider()
        if (customDomains.isEmpty() && !enablePublicCfPoolProvider()) return false
        val candidates = cfDomainPool.nextCandidates(customDomains, limit = 5)

        val transportModes = buildList {
            val preferPlain = allowPlain && !disableSecure && !cfDomainPool.prefersTls
            if (preferPlain) add(false to false)
            if (!disableSecure) {
                if (socks != null) add(true to true)
                add(true to false)
            }
            if (allowPlain) {
                if (!preferPlain) add(false to false)
                if (socks != null) add(false to true)
            }
        }

        val errors = mutableListOf<String>()
        for (base in candidates) {
            currentCoroutineContext().ensureActive()
            val host = "kws$mappedDc.$base"
            for ((secure, useSocks) in transportModes) {
                currentCoroutineContext().ensureActive()
                if (!useSocks && cfDomainPool.isInCooldown(base, secure)) continue
                val ws = try {
                    RawWebSocketClient.connect(
                        connectHost = host,
                        domainHeader = host,
                        path = "/apiws",
                        sniHost = host,
                        verifyHostname = host,
                        socks = if (useSocks) socks else null,
                        timeoutMs = CF_CONNECT_TIMEOUT_MS,
                        secure = secure,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!useSocks) {
                        cfDomainPool.markFailed(base, secure)
                    }
                    val tag = "${if (secure) "443" else "80"}${if (useSocks) "+dpi" else ""}"
                    errors.add("$base[$tag]=${e.javaClass.simpleName}(${(e.message ?: "").take(55)})")
                    continue
                }

                cfDomainPool.markSuccess(base, secure, useSocks)
                cfProxyCount.incrementAndGet()
                val port = if (secure) 443 else 80
                val via = if (useSocks) " +ByeDPI" else ""
                val transport = if (secure) "WSS" else "WS"
                recordActiveChannel(parsed.isMedia, "CF Proxy $transport ($host:$port$via)")
                publishStats(running = true)
                AppLogger.infoTg("$sessionTag → CF Proxy ($host:$port$via)")
                val splitter = MsgSplitter(parsed.protoInt)
                ws.use {
                    it.sendBinary(relayInit)
                    bridgeWs(
                        client,
                        inp,
                        out,
                        it,
                        ctx,
                        splitter = splitter,
                        sessionTag = sessionTag,
                        cfDomainBase = base,
                        dc = dc,
                        isMedia = parsed.isMedia,
                        cfSecure = secure,
                    )
                }
                return true
            }
        }
        if (errors.isNotEmpty()) {
            AppLogger.warnTg("CF Proxy для DC$dc не прошёл (${errors.take(4).joinToString("; ")})")
        }
        return false
    }

    private suspend fun tryTcpFallback(
        client: Socket,
        inp: DataInputStream,
        out: java.io.OutputStream,
        relayInit: ByteArray,
        ctx: CryptoCtx,
        dc: Int,
        mediaLabel: String,
    ) {
        val dstIp = MtProtoConstants.DC_DEFAULT_IPS[dc] ?: return
        val now = System.currentTimeMillis()
        val retryAt = tcpBackoffUntilMs[dc] ?: 0L
        if (now < retryAt) return

        val remote = try {
            RawWebSocketClient.openTcpViaOptionalSocks(dstIp, 443, null, timeoutMs = 4500)
        } catch (directErr: Exception) {
            val socks = socksEndpointProvider()
            if (socks != null) {
                try {
                    RawWebSocketClient.openTcpViaOptionalSocks(dstIp, 443, socks, timeoutMs = 4500)
                } catch (socksErr: Exception) {
                    recordTcpFailure(dc, mediaLabel, now, socksErr)
                    return
                }
            } else {
                recordTcpFailure(dc, mediaLabel, now, directErr)
                return
            }
        }

        tcpFailures.remove(dc)
        tcpBackoffUntilMs.remove(dc)
        recordActiveChannel(mediaLabel.isNotBlank(), "Direct TCP ($dstIp:443)")
        publishStats(running = true)
        AppLogger.infoTg("DC$dc$mediaLabel → прямой TCP ($dstIp:443)")

        remote.use { rem ->
            val remOut = rem.getOutputStream()
            val remIn = rem.getInputStream()
            remOut.write(relayInit)
            remOut.flush()

            coroutineScope {
                val upJob: Job = launch(Dispatchers.IO) {
                    val buf = ByteArray(32 * 1024)
                    try {
                        while (isActive) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            bytesUpCounter.addAndGet(n.toLong())
                            val plain = ctx.cltDec.update(buf, 0, n)
                            val reenc = ctx.tgEnc.update(plain)
                            remOut.write(reenc)
                            remOut.flush()
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            rem.close()
                        } catch (_: Exception) {
                        }
                    }
                }

                val downJob: Job = launch(Dispatchers.IO) {
                    val buf = ByteArray(32 * 1024)
                    try {
                        while (isActive) {
                            val n = remIn.read(buf)
                            if (n <= 0) break
                            bytesDownCounter.addAndGet(n.toLong())
                            val plain = ctx.tgDec.update(buf, 0, n)
                            val reenc = ctx.cltEnc.update(plain)
                            out.write(reenc)
                            out.flush()
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            client.close()
                        } catch (_: Exception) {
                        }
                    }
                }

                upJob.join()
                downJob.cancel()
            }
        }
    }

    private fun recordTcpFailure(dc: Int, mediaLabel: String, now: Long, e: Exception?) {
        val fails = (tcpFailures[dc] ?: 0) + 1
        tcpFailures[dc] = fails
        val backoffSec = minOf(30L * (1L shl minOf(fails - 1, 6)), 1800L)
        tcpBackoffUntilMs[dc] = now + backoffSec * 1000L
        val detail = e?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""
        AppLogger.warnTg("DC$dc$mediaLabel недоступен$detail (повтор TCP через ${backoffSec}с)")
    }

    private suspend fun bridgeWs(
        client: Socket,
        inp: DataInputStream,
        out: java.io.OutputStream,
        ws: RawWebSocketClient,
        ctx: CryptoCtx,
        splitter: MsgSplitter?,
        sessionTag: String,
        cfDomainBase: String?,
        dc: Int = 0,
        isMedia: Boolean = false,
        workerHost: String? = null,
        workerSecure: Boolean? = null,
        cfSecure: Boolean? = null,
    ) = coroutineScope {
        val startedMs = System.currentTimeMillis()
        val sessionUp = AtomicLong(0L)
        val sessionDown = AtomicLong(0L)
        val closeReason = AtomicReference<String?>(null)

        // Do NOT send client-side WebSocket OP_PING frames: Telegram gateway terminates sessions with upstream EOF.
        ws.setReadTimeout(WS_READ_TIMEOUT_MS)

        val upJob = launch(Dispatchers.IO) {
            val buf = ByteArray(64 * 1024)
            try {
                while (isActive) {
                    val n = inp.read(buf)
                    if (n <= 0) {
                        if (splitter != null) {
                            val tail = splitter.flush()
                            if (tail.isNotEmpty()) {
                                ws.sendBinary(tail[0])
                            }
                        }
                        closeReason.compareAndSet(null, "client EOF")
                        break
                    }
                    sessionUp.addAndGet(n.toLong())
                    bytesUpCounter.addAndGet(n.toLong())
                    val plain = ctx.cltDec.update(buf, 0, n)
                    val reenc = ctx.tgEnc.update(plain)
                    if (splitter != null) {
                        val parts = splitter.split(reenc, plain)
                        if (parts.size == 1) {
                            ws.sendBinary(parts[0])
                        } else if (parts.size > 1) {
                            ws.sendBatch(parts)
                        }
                    } else {
                        ws.sendBinary(reenc)
                    }
                    publishStats(running = true)
                }
            } catch (e: Exception) {
                closeReason.compareAndSet(null, "client: ${e.javaClass.simpleName}")
            } finally {
                ws.close()
            }
        }

        val downJob = launch(Dispatchers.IO) {
            try {
                while (isActive) {
                    val frame = ws.recv()
                    if (frame == null) {
                        closeReason.compareAndSet(null, "upstream EOF")
                        break
                    }
                    sessionDown.addAndGet(frame.size.toLong())
                    bytesDownCounter.addAndGet(frame.size.toLong())
                    val plain = ctx.tgDec.update(frame)
                    val reenc = ctx.cltEnc.update(plain)
                    out.write(reenc)
                    out.flush()
                    publishStats(running = true)
                }
            } catch (e: Exception) {
                closeReason.compareAndSet(null, "upstream: ${e.javaClass.simpleName}")
            } finally {
                try {
                    client.close()
                } catch (_: Exception) {
                }
            }
        }

        try {
            upJob.join()
            downJob.cancel()
        } finally {
            downJob.cancel()
            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
            val elapsedSec = elapsedMs / 1000.0
            val reason = closeReason.get() ?: "normal"
            AppLogger.infoTg(
                String.format(
                    Locale.US,
                    "%s закрыта (%s): ↑%s ↓%s за %.1fс",
                    sessionTag,
                    reason,
                    formatShortBytes(sessionUp.get()),
                    formatShortBytes(sessionDown.get()),
                    elapsedSec,
                )
            )
            if (reason == "upstream EOF" && cfDomainBase != null) {
                val rotated = cfDomainPool.recordUpstreamEof(
                    domain = cfDomainBase,
                    elapsedMs = elapsedMs,
                    enabled = softWatchdogProvider(),
                )
                if (rotated) {
                    AppLogger.warnTg("Watchdog: домен $cfDomainBase дал серию быстрых обрывов — переключение на другой CF-домен")
                    onWatchdogNotice("Watchdog: переключён CF-домен после серии обрывов ($cfDomainBase)")
                }
            }
            if (cfDomainBase != null && cfSecure == true && allowPlainWebSocketProvider()) {
                val switchedToPlain = cfDomainPool.recordTlsSessionClose(
                    reason = reason,
                    bytesUp = sessionUp.get(),
                    bytesDown = sessionDown.get(),
                    elapsedMs = elapsedMs,
                )
                if (switchedToPlain) {
                    AppLogger.warnTg("CF Proxy :443 зависает (~16 КБ) — временное переключение на порт 80 (10 мин)")
                    onWatchdogNotice("Обнаружен блок 16 КБ на TLS:443 — временный переход на порт 80")
                }
            }
            if (isMedia && cfDomainBase == null && workerHost == null && dc > 0) {
                if (sessionDown.get() >= DIRECT_MEDIA_STALL_MAX_DOWN_BYTES) {
                    directMediaCooldownUntilMs.remove(dc)
                    synchronized(directMediaLock) {
                        directMediaFailTimestamps[dc]?.clear()
                    }
                } else if (reason == "upstream EOF" || reason == "client EOF") {
                    val now = System.currentTimeMillis()
                    val stalled = synchronized(directMediaLock) {
                        val queue = directMediaFailTimestamps.getOrPut(dc) { ArrayDeque() }
                        while (queue.isNotEmpty() && now - queue.first() > DIRECT_MEDIA_STALL_WINDOW_MS) {
                            queue.removeFirst()
                        }
                        queue.addLast(now)
                        if (queue.size >= 2) {
                            directMediaCooldownUntilMs[dc] = now + DIRECT_MEDIA_COOLDOWN_MS
                            queue.clear()
                            true
                        } else {
                            false
                        }
                    }
                    if (stalled) {
                        AppLogger.warnTg("DC$dc media: Direct WS не отдаёт данные — временный перевод медиа на CF/Worker")
                    }
                }
            }
            if (workerHost != null && workerSecure != null) {
                val key = workerHost to workerSecure
                if (sessionDown.get() > 0L) {
                    workerZeroByteFailures.remove(key)
                } else if (sessionUp.get() > 0L && elapsedMs >= 3_000L) {
                    val fails = workerZeroByteFailures.merge(key, 1, Int::plus) ?: 1
                    if (fails >= 2) {
                        workerCooldownUntilMs[key] = System.currentTimeMillis() + WORKER_ZERO_BYTE_COOLDOWN_MS
                        workerZeroByteFailures.remove(key)
                        val port = if (workerSecure) 443 else 80
                        AppLogger.warnTg("CF Worker ($workerHost:$port) не отвечает (↓0B) — временный переход на резервный канал")
                    }
                }
            }
        }
    }

    private fun formatShortBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
    }

    private fun publishStats(running: Boolean) {
        _stats.value = TgProxyStats(
            running = running && serverSocket != null,
            activeSessions = activeCount.get(),
            directWsSessions = directWsCount.get(),
            workerSessions = workerCount.get(),
            cfProxySessions = cfProxyCount.get(),
            lastActiveChannel = lastChannel,
            lastMediaChannel = lastMediaChannel,
            bytesUp = bytesUpCounter.get(),
            bytesDown = bytesDownCounter.get(),
        )
    }

    companion object {
        private const val DEFAULT_CHANNEL_LABEL = "Ожидание подключения Telegram…"
        private const val POOL_MAX_AGE_MS = 45_000L
        private const val WS_IP_COOLDOWN_MS = 20_000L
        private const val WORKER_CONNECT_TIMEOUT_MS = 3000
        private const val CF_CONNECT_TIMEOUT_MS = 3500
        private const val DIRECT_RECENT_SUCCESS_GRACE_MS = 5_000L
        private const val DIRECT_MEDIA_STALL_MAX_DOWN_BYTES = 4096L
        private const val DIRECT_MEDIA_STALL_WINDOW_MS = 45_000L
        private const val DIRECT_MEDIA_COOLDOWN_MS = 10 * 60_000L
        private const val WORKER_ZERO_BYTE_COOLDOWN_MS = 120_000L
        private const val WS_READ_TIMEOUT_MS = 115_000
        private const val CF_CACHE_TTL_MS = 12 * 3600_000L
        private const val FRONTING_SNI = "sprinthost.ru"

        internal fun shouldRouteMediaBeforeDirectWs(
            mediaViaCfOrWorker: Boolean,
            isMedia: Boolean,
            isTestDc: Boolean,
            hasCustomWorker: Boolean,
            canCfProxy: Boolean,
            directMediaStalled: Boolean = false,
        ): Boolean = isMedia && !isTestDc && (hasCustomWorker || canCfProxy) &&
            (mediaViaCfOrWorker || directMediaStalled)

        internal fun directWsBackoffMs(consecutiveFailures: Int): Long = when {
            consecutiveFailures <= 2 -> WS_IP_COOLDOWN_MS
            consecutiveFailures == 3 -> 120_000L
            consecutiveFailures == 4 -> 300_000L
            else -> 900_000L
        }

        internal fun workerBackoffMs(consecutiveFailures: Int): Long = when {
            consecutiveFailures <= 1 -> 120_000L
            consecutiveFailures == 2 -> 300_000L
            else -> 900_000L
        }
    }
}
