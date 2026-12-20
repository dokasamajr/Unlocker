package com.unlocker.app.data

import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.tgws.MtProtoConstants

/**
 * Pure Kotlin RFC 8259 JSON encoder and recursive-descent parser with zero external
 * dependencies (works identically in Android runtime and pure JVM unit tests).
 */
object ProfileJsonCodec {

    private const val FORMAT_VERSION = 1

    fun encodeProfilesJson(profiles: List<UnlockerProfile>): String = buildString {
        appendLine("{")
        appendLine("  \"formatVersion\": $FORMAT_VERSION,")
        append("  \"profiles\": [")
        if (profiles.isEmpty()) {
            appendLine("]")
        } else {
            appendLine()
            profiles.forEachIndexed { idx, p ->
                appendProfile(p, indent = "    ")
                if (idx < profiles.lastIndex) append(",")
                appendLine()
            }
            appendLine("  ]")
        }
        append("}")
    }

    fun decodeProfilesJson(raw: String): Result<List<UnlockerProfile>> = runCatching {
        val root = parseJsonObject(raw)
            ?: throw IllegalArgumentException("Некорректный JSON-файл профилей")

        @Suppress("UNCHECKED_CAST")
        val rawProfiles = root["profiles"] as? List<*>
            ?: throw IllegalArgumentException("В JSON отсутствует массив \"profiles\"")

        val parsed = rawProfiles.mapIndexed { idx, item ->
            val obj = (item as? Map<*, *>)?.let { coerceStringMap(it) }
                ?: throw IllegalArgumentException("Некорректный объект профиля #$idx")
            decodeProfile(obj, idx)
        }
        parsed
    }

    fun decodeProfile(obj: Map<String, Any?>, fallbackIndex: Int = 0): UnlockerProfile {
        val id = (obj["id"] as? String)?.takeIf { it.isNotBlank() }
            ?: "profile_${System.currentTimeMillis()}_$fallbackIndex"
        val name = (obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Профиль ${fallbackIndex + 1}"
        val icon = ProfileIcon.fromId(obj["icon"] as? String)
        val autoBind = NetworkAutoBind.fromId(obj["autoBind"] as? String)
        val enableYouTube = (obj["enableYouTube"] as? Boolean) ?: true
        val enableTelegram = (obj["enableTelegram"] as? Boolean) ?: true
        val updatedAtMs = (obj["updatedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()

        val ytObj = (obj["yt"] as? Map<*, *>)?.let { coerceStringMap(it) }.orEmpty()
        val rawPkgs = (ytObj["whitelistedPackages"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()

        val yt = YtProfileSettings(
            strategy = DpiStrategy.fromId(ytObj["strategy"] as? String),
            routingMode = VpnRoutingMode.fromId(ytObj["routingMode"] as? String),
            whitelistedPackages = rawPkgs,
            quicMode = QuicMode.fromId(ytObj["quicMode"] as? String),
            enableIpv6 = (ytObj["enableIpv6"] as? Boolean) ?: false,
            dnsServer = (ytObj["dnsServer"] as? String)?.takeIf { it.isNotBlank() } ?: "1.1.1.1",
            customArgs = (ytObj["customArgs"] as? String) ?: "",
            socksPort = ((ytObj["socksPort"] as? Number)?.toInt() ?: 1080).coerceIn(1024, 65535),
        )

        val tgObj = (obj["tg"] as? Map<*, *>)?.let { coerceStringMap(it) }.orEmpty()
        val tg = TgProfileSettings(
            listenPort = ((tgObj["listenPort"] as? Number)?.toInt() ?: 1443).coerceIn(1024, 65535),
            channelMode = TgChannelMode.fromId(tgObj["channelMode"] as? String),
            privacyMode = (tgObj["privacyMode"] as? String)?.let { TgPrivacyMode.fromId(it) },
            mediaViaCfOrWorker = (tgObj["mediaViaCfOrWorker"] as? Boolean) ?: true,
            workerDomainsRaw = (tgObj["workerDomainsRaw"] as? String) ?: "",
            customCfProxyDomainsRaw = (tgObj["customCfProxyDomainsRaw"] as? String) ?: "",
            enablePublicCfPool = (tgObj["enablePublicCfPool"] as? Boolean) ?: true,
            disableSecurePort80 = (tgObj["disableSecurePort80"] as? Boolean) ?: false,
            dcRedirectsRaw = (tgObj["dcRedirectsRaw"] as? String)?.takeIf { it.isNotBlank() }
                ?: MtProtoConstants.DEFAULT_DC_REDIRECTS_TEXT,
            enableMiniByeDpi = (tgObj["enableMiniByeDpi"] as? Boolean) ?: false,
            miniDpiPreset = MiniDpiPreset.fromId(tgObj["miniDpiPreset"] as? String),
        )

        return UnlockerProfile(
            id = id,
            name = name,
            icon = icon,
            autoBind = autoBind,
            enableYouTube = enableYouTube,
            enableTelegram = enableTelegram,
            yt = yt,
            tg = tg,
            updatedAtMs = updatedAtMs,
        )
    }

    private fun StringBuilder.appendProfile(p: UnlockerProfile, indent: String) {
        val inner = "$indent  "
        val deep = "$inner  "
        appendLine("$indent{")
        appendLine("${inner}\"id\": ${quote(p.id)},")
        appendLine("${inner}\"name\": ${quote(p.name)},")
        appendLine("${inner}\"icon\": ${quote(p.icon.id)},")
        appendLine("${inner}\"autoBind\": ${quote(p.autoBind.id)},")
        appendLine("${inner}\"enableYouTube\": ${p.enableYouTube},")
        appendLine("${inner}\"enableTelegram\": ${p.enableTelegram},")
        appendLine("${inner}\"updatedAtMs\": ${p.updatedAtMs},")

        appendLine("${inner}\"yt\": {")
        appendLine("${deep}\"strategy\": ${quote(p.yt.strategy.id)},")
        appendLine("${deep}\"routingMode\": ${quote(p.yt.routingMode.id)},")
        val pkgs = p.yt.whitelistedPackages.sorted().joinToString(", ") { quote(it) }
        appendLine("${deep}\"whitelistedPackages\": [$pkgs],")
        appendLine("${deep}\"quicMode\": ${quote(p.yt.quicMode.id)},")
        appendLine("${deep}\"enableIpv6\": ${p.yt.enableIpv6},")
        appendLine("${deep}\"dnsServer\": ${quote(p.yt.dnsServer)},")
        appendLine("${deep}\"customArgs\": ${quote(p.yt.customArgs)},")
        appendLine("${deep}\"socksPort\": ${p.yt.socksPort}")
        appendLine("${inner}},")

        appendLine("${inner}\"tg\": {")
        appendLine("${deep}\"listenPort\": ${p.tg.listenPort},")
        appendLine("${deep}\"channelMode\": ${quote(p.tg.channelMode.id)},")
        p.tg.privacyMode?.let { appendLine("${deep}\"privacyMode\": ${quote(it.id)},") }
        appendLine("${deep}\"mediaViaCfOrWorker\": ${p.tg.mediaViaCfOrWorker},")
        appendLine("${deep}\"workerDomainsRaw\": ${quote(p.tg.workerDomainsRaw)},")
        appendLine("${deep}\"customCfProxyDomainsRaw\": ${quote(p.tg.customCfProxyDomainsRaw)},")
        appendLine("${deep}\"enablePublicCfPool\": ${p.tg.enablePublicCfPool},")
        appendLine("${deep}\"disableSecurePort80\": ${p.tg.disableSecurePort80},")
        appendLine("${deep}\"dcRedirectsRaw\": ${quote(p.tg.dcRedirectsRaw)},")
        appendLine("${deep}\"enableMiniByeDpi\": ${p.tg.enableMiniByeDpi},")
        appendLine("${deep}\"miniDpiPreset\": ${quote(p.tg.miniDpiPreset.id)}")
        appendLine("${inner}}")
        append("$indent}")
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u%04x".format(ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }

    private fun coerceStringMap(raw: Map<*, *>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(raw.size)
        for ((k, v) in raw) {
            if (k is String) out[k] = v
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    fun parseJsonObject(raw: String): Map<String, Any?>? {
        return try {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parser = JsonParser(trimmed)
            val value = parser.parseValue()
            parser.skipWhitespace()
            if (!parser.isEof()) return null
            value as? Map<String, Any?>
        } catch (_: Exception) {
            null
        }
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun isEof(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) {
                pos++
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (peek('}')) {
                    pos++
                    break
                }
                expect(',')
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (peek(']')) {
                    pos++
                    break
                }
                expect(',')
            }
            return list
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Invalid unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape \\$esc")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected $literal at $pos")
            }
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            var isFloat = false
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= src.length || !src[pos].isDigit()) throw IllegalArgumentException("Invalid fraction")
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || !src[pos].isDigit()) throw IllegalArgumentException("Invalid exponent")
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDouble()
            } else {
                val asLong = token.toLong()
                if (asLong in Int.MIN_VALUE..Int.MAX_VALUE) asLong.toInt() else asLong
            }
        }

        private fun expect(ch: Char) {
            if (pos >= src.length || src[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at $pos")
            }
            pos++
        }

        private fun peek(ch: Char): Boolean = pos < src.length && src[pos] == ch
    }
}
