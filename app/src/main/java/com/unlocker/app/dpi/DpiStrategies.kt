package com.unlocker.app.dpi

import com.unlocker.app.data.QuicMode

/**
 * 17 seccomp-safe DPI bypass strategies for Android (ByeDPI / ciadpi).
 *
 * IMPORTANT Android constraint:
 * Never emit TCP `-f` / `--fake` because byedpi's Linux TCP fake path calls `vmsplice()`,
 * which Android 8+ seccomp-bpf terminates immediately with SIGSYS.
 */
enum class DpiStrategy(
    val id: String,
    val shortName: String,
    val title: String,
    val description: String,
    val tcpArgs: List<String>,
) {
    S1_DISORDER_TLSREC(
        id = "s1_disorder_tlsrec",
        shortName = "S1 Disorder+TLSRec",
        title = "1. Disorder + TLSRec (Базовая)",
        description = "-d 1 -r 1+s -M h,d (+ auto OOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-d", "1", "-r", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-o", "1+s", "-r", "2+s",
        ),
    ),
    S2_OOB_TLSREC(
        id = "s2_oob_tlsrec",
        shortName = "S2 OOB+TLSRec",
        title = "2. OOB + TLSRec (Моб. сети)",
        description = "-o 1 -r 1+s -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "1", "-r", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "2+s",
        ),
    ),
    S3_DISOOB_TLSREC(
        id = "s3_disoob_tlsrec",
        shortName = "S3 DisOOB+TLSRec",
        title = "3. DisOOB + TLSRec",
        description = "-q 1+s -r 1+s -M h,d (+ auto Disorder)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1+s", "-r", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-d", "1", "-r", "2+s",
        ),
    ),
    S4_SPLIT_DISORDER_NO_TLSREC(
        id = "s4_split_disorder",
        shortName = "S4 Split+Disorder",
        title = "4. Split + Disorder (Без TLSRec)",
        description = "-s 1 -d 3+s -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-s", "1", "-d", "3+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S5_OOB_SPLIT_YTIMG(
        id = "s5_oob_split",
        shortName = "S5 OOB+Split SNI",
        title = "5. OOB + Split SNI (Классика ytimg)",
        description = "-o 1 -s 1+s -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "1", "-s", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S6_MULTISPLIT_SNI(
        id = "s6_multisplit_sni",
        shortName = "S6 MultiSplit SNI",
        title = "6. MultiSplit SNI (3 разреза)",
        description = "-s 0+s -s 2+s -s 5+s -M h,d (+ auto OOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-s", "0+s", "-s", "2+s", "-s", "5+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-o", "1", "-r", "1+s",
        ),
    ),
    S7_SPLIT_DISORDER_SNI(
        id = "s7_split_disorder_sni",
        shortName = "S7 Split+DisSNI",
        title = "7. Split + Disorder SNI + Auto",
        description = "-s 1 -d 1+s (+ auto -o 1 -s 2+s)",
        tcpArgs = listOf(
            "-K", "t,h", "-s", "1", "-d", "1+s",
            "-A", "torst,ssl_err", "-K", "t", "-o", "1", "-s", "2+s",
        ),
    ),
    S8_MULTISPLIT_DISOOB(
        id = "s8_multisplit_disoob",
        shortName = "S8 Multi+DisOOB",
        title = "8. MultiSplit + DisOOB (Жёсткий ТСПУ)",
        description = "-s 1 -s 2+s -d 3+s -r 1+s -M h,d,r (+ auto -q 1+s -r 3+s)",
        tcpArgs = listOf(
            "-K", "t,h", "-s", "1", "-s", "2+s", "-d", "3+s", "-r", "1+s", "-M", "h,d,r",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "3+s",
        ),
    ),
    S9_TLSREC_MID_DISORDER(
        id = "s9_tlsrec_mid",
        shortName = "S9 TLSRecMid+Dis",
        title = "9. TLSRec в центре SNI + Disorder",
        description = "-r 0+sm -d 1 -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-r", "0+sm", "-d", "1", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S10_OOB_MID_ZERO(
        id = "s10_oob_mid_zero",
        shortName = "S10 OOB Mid+Null",
        title = "10. OOB в центре SNI (байт 0x00)",
        description = "-o 0+sm -e \\x00 -s 1 -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "0+sm", "-e", "\\x00", "-s", "1", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S11_MOBILE_MULTI_DISORDER(
        id = "s11_mobile_multi",
        shortName = "S11 Mobile MultiDis",
        title = "11. Мобильная (MultiDisorder SNI)",
        description = "-d 1 -s 0+s -d 3+s -s 6+s -M h,d (+ auto DisOOB)",
        tcpArgs = listOf(
            "-K", "t,h", "-d", "1", "-s", "0+s", "-d", "3+s", "-s", "6+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S12_SPLIT2_TLSREC_AUTO(
        id = "s12_split2_tlsrec",
        shortName = "S12 Split2+TLSRec",
        title = "12. Split 2 + TLSRec + Auto",
        description = "-s 2 -r 1+s -M h,d (+ auto -q 1+s -s 1)",
        tcpArgs = listOf(
            "-K", "t,h", "-s", "2", "-r", "1+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-s", "1",
        ),
    ),
    S13_DISOOB_DROPSACK(
        id = "s13_disoob_dropsack",
        shortName = "S13 DisOOB+DropSACK",
        title = "13. DisOOB + DropSACK (Моб. сеть)",
        description = "-q 1+s -r 1+s -Y -M h,d (+ auto -q 1 -r 2+s -Y)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1+s", "-r", "1+s", "-Y", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1", "-r", "2+s", "-Y",
        ),
    ),
    S14_DISOOB_SPLIT_SNI(
        id = "s14_disoob_split_sni",
        shortName = "S14 DisOOB+SplitSNI",
        title = "14. DisOOB + Split SNI (Моб. сеть)",
        description = "-q 1+s -s 2+s -M h,d (+ auto -q 1+s -r 1+s)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1+s", "-s", "2+s", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s",
        ),
    ),
    S15_DISOOB_CLEAN(
        id = "s15_disoob_clean",
        shortName = "S15 DisOOB Чистый",
        title = "15. DisOOB Чистый (без mod-http)",
        description = "-q 1 -r 1+s (+ auto -q 2+s -r 2+s)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1", "-r", "1+s",
            "-A", "torst,ssl_err", "-K", "t", "-q", "2+s", "-r", "2+s",
        ),
    ),
    S16_OOB_DROPSACK_TLSREC(
        id = "s16_oob_dropsack",
        shortName = "S16 OOB+DropSACK",
        title = "16. OOB + DropSACK + TLSRec (Wi-Fi)",
        description = "-o 1 -r 1+s -Y -M h,d (+ auto DisOOB -Y)",
        tcpArgs = listOf(
            "-K", "t,h", "-o", "1", "-r", "1+s", "-Y", "-M", "h,d",
            "-A", "torst,ssl_err", "-K", "t", "-q", "1+s", "-r", "1+s", "-Y",
        ),
    ),
    S17_DISOOB_TLSREC_3S(
        id = "s17_disoob_tlsrec_3s",
        shortName = "S17 DisOOB+TLS3",
        title = "17. DisOOB + TLSRec 3+s (Моб. сеть)",
        description = "-q 1+s -r 3+s (+ auto -q 2+s -r 1+s)",
        tcpArgs = listOf(
            "-K", "t,h", "-q", "1+s", "-r", "3+s",
            "-A", "torst,ssl_err", "-K", "t", "-q", "2+s", "-r", "1+s",
        ),
    );

    fun buildArgs(
        port: Int,
        assets: ExtractedDpiAssets,
        quicMode: QuicMode = QuicMode.UDP_FAKE,
        customArgsRaw: String = "",
    ): List<String> {
        val base = buildList {
            add("-i"); add("127.0.0.1")
            add("-p"); add(port.toString())
            add("-c"); add("512")
            add("-b"); add("32768")
        }

        val customTokens = tokenizeCommandLine(customArgsRaw)
        if (customTokens.isNotEmpty()) {
            return base + customTokens
        }

        val udpGroups = buildList {
            when (quicMode) {
                QuicMode.ICMP_REJECT -> {
                    add("-K"); add("u")
                    add("-V"); add("443")
                    add("-0")
                    add("-A"); add("none")
                }
                QuicMode.UDP_FAKE -> {
                    add("-K"); add("u")
                    add("-V"); add("443")
                    add("-a"); add("6")
                    add("-l"); add(assets.quicFakeFile.absolutePath)
                    add("-A"); add("none")
                }
                QuicMode.OFF -> Unit
            }
        }

        return base + udpGroups + tcpArgs
    }

    companion object {
        fun fromId(id: String?): DpiStrategy =
            entries.firstOrNull { it.id == id } ?: S16_OOB_DROPSACK_TLSREC

        fun tokenizeCommandLine(raw: String): List<String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val tokens = mutableListOf<String>()
            val current = StringBuilder()
            var quoteChar: Char? = null
            for (ch in trimmed) {
                when {
                    quoteChar != null -> {
                        if (ch == quoteChar) {
                            quoteChar = null
                        } else {
                            current.append(ch)
                        }
                    }
                    ch == '"' || ch == '\'' -> quoteChar = ch
                    ch.isWhitespace() -> {
                        if (current.isNotEmpty()) {
                            tokens.add(current.toString())
                            current.setLength(0)
                        }
                    }
                    else -> current.append(ch)
                }
            }
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
            }
            return tokens
        }
    }
}
