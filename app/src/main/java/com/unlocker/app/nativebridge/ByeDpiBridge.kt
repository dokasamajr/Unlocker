package com.unlocker.app.nativebridge

import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 3 proven seccomp-safe presets for Android (no TCP `-f`/`--fake` / `vmsplice`).
 * Uses `-X` (IPv4-only) for Telegram proxy upstream dials.
 */
enum class MiniDpiPreset(
    val id: String,
    val shortName: String,
    val title: String,
    val cliSummary: String,
    val tcpArgs: List<String>,
) {
    WIFI_OOB_DROPSACK(
        id = "wifi_oob_dropsack",
        shortName = "Wi-Fi OOB+DropSACK",
        title = "Wi-Fi: OOB + DropSACK + TLSRec",
        cliSummary = "-K t,h -o 1 -r 1+s -Y -M h,d (+ auto DisOOB -Y)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "1", "-r", "1+s", "-Y", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s", "-Y",
        ),
    ),
    MOBILE_DISOOB_DROPSACK(
        id = "mobile_disoob_dropsack",
        shortName = "Моб. DisOOB+DropSACK",
        title = "Моб. сеть: DisOOB + DropSACK + TLSRec",
        cliSummary = "-K t,h -q 1+s -r 1+s -Y -M h,d (+ auto -q 1 -r 2+s -Y)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1+s", "-r", "1+s", "-Y", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1", "-r", "2+s", "-Y",
        ),
    ),
    OOB_SPLIT_SNI(
        id = "oob_split_sni",
        shortName = "OOB+Split SNI",
        title = "Универсальный: OOB + Split SNI",
        cliSummary = "-K t,h -o 1 -s 1+s -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "1", "-s", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    );

    fun buildArgs(port: Int = ByeDpiBridge.MINI_DPI_PORT): List<String> {
        return listOf(
            "-i", "127.0.0.1",
            "-p", port.toString(),
            "-c", "256",
            "-b", "32768",
            "-X",
        ) + tcpArgs
    }

    companion object {
        fun fromId(id: String?): MiniDpiPreset =
            entries.firstOrNull { it.id == id } ?: WIFI_OOB_DROPSACK
    }
}

/**
 * Thread-safe singleton bridge around libbyedpi.so.
 * Because byedpi holds process-global state (`params`), VPN mode, standalone mini-ByeDPI,
 * and diagnostic runners serialize access through this controller so they never collide.
 */
object ByeDpiBridge {
    const val DEFAULT_VPN_PORT = 1080
    const val YT_DIAG_PORT = 1081
    const val MINI_DPI_PORT = 1085
    const val TG_DIAG_PORT = 1086

    init {
        System.loadLibrary("byedpi")
    }

    private val mutex = Mutex()
    @Volatile
    private var activeFd: Int = -1
    @Volatile
    var activePort: Int = DEFAULT_VPN_PORT
        private set
    private var loopJob: Job? = null

    val isRunning: Boolean
        get() = activeFd >= 0 && loopJob?.isActive == true

    suspend fun start(
        scope: CoroutineScope,
        args: List<String>,
        port: Int = DEFAULT_VPN_PORT,
        logCommand: Boolean = true,
    ): Boolean = mutex.withLock {
        if (isRunning) {
            stopUnlocked()
        }
        val fullArgs = listOf("ciadpi") + args
        if (logCommand) {
            AppLogger.infoYt("Запуск ByeDPI (127.0.0.1:$port)")
        }

        val fd = nativeCreateSocket(fullArgs.toTypedArray(), port)
        require(fd != -2) { "Аргументы ByeDPI не должны менять локальный адрес или порт прокси" }
        if (fd < 0) {
            AppLogger.errorYt("Ошибка инициализации сокета ByeDPI (код $fd)")
            return false
        }

        activeFd = fd
        activePort = port
        loopJob = scope.launch(Dispatchers.IO) {
            val rc = nativeStartLoop(fd)
            if (logCommand) {
                AppLogger.infoYt("Цикл ByeDPI завершён (rc=$rc)")
            }
            activeFd = -1
        }
        return true
    }

    suspend fun stop() = mutex.withLock {
        stopUnlocked()
    }

    private suspend fun stopUnlocked() {
        val fd = activeFd
        val job = loopJob
        if (fd >= 0) {
            nativeStopLoop(fd)
        }
        activeFd = -1
        loopJob = null
        withTimeoutOrNull(2500L) {
            job?.join()
        }
    }

    private external fun nativeCreateSocket(args: Array<String>, port: Int): Int
    private external fun nativeStartLoop(serverFd: Int): Int
    private external fun nativeStopLoop(serverFd: Int): Int
}
