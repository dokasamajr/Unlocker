package com.unlocker.app.tgws

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

object MtProtoConstants {
    const val HANDSHAKE_LEN = 64
    const val SKIP_LEN = 8
    const val PREKEY_LEN = 32
    const val IV_LEN = 16
    const val PROTO_TAG_POS = 56
    const val DC_IDX_POS = 60

    const val PROTO_ABRIDGED_INT = 0xEFEFEFEF.toInt()
    const val PROTO_INTERMEDIATE_INT = 0xEEEEEEEE.toInt()
    const val PROTO_PADDED_INTERMEDIATE_INT = 0xDDDDDDDD.toInt()

    const val DEFAULT_DC_REDIRECTS_TEXT = "2:149.154.167.220, 4:149.154.167.220"

    val DC_DEFAULT_IPS: Map<Int, String> = mapOf(
        1 to "149.154.175.50",
        2 to "149.154.167.51",
        3 to "149.154.175.100",
        4 to "149.154.167.91",
        5 to "149.154.171.5",
        203 to "91.105.192.100",
    )

    val DEFAULT_DC_REDIRECTS: Map<Int, String> = mapOf(
        2 to "149.154.167.220",
        4 to "149.154.167.220",
    )

    fun wsDomains(dc: Int, isMedia: Boolean): List<String> {
        val mappedDc = if (dc == 203) 2 else dc
        return if (!isMedia) {
            listOf("kws$mappedDc.web.telegram.org")
        } else {
            listOf("kws$mappedDc-1.web.telegram.org", "kws$mappedDc.web.telegram.org")
        }
    }
}

class AesCtrStream(key: ByteArray, iv: ByteArray) {
    private val ecbCipher: Cipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    }
    private val counter: ByteArray = iv.copyOf(16)
    private val keystreamBlock = ByteArray(16)
    private var ksOffset: Int = 16

    init {
        require(key.size == 32) { "AES-256 key must be 32 bytes" }
        require(iv.size == 16) { "CTR IV must be 16 bytes" }
    }

    fun update(input: ByteArray, offset: Int = 0, length: Int = input.size - offset): ByteArray {
        if (length == 0) return ByteArray(0)
        val out = ByteArray(length)
        var inPos = offset
        var outPos = 0
        var remaining = length

        while (remaining > 0) {
            if (ksOffset >= 16) {
                ecbCipher.doFinal(counter, 0, 16, keystreamBlock, 0)
                incrementCounter()
                ksOffset = 0
            }
            val chunk = minOf(remaining, 16 - ksOffset)
            for (i in 0 until chunk) {
                out[outPos + i] = (input[inPos + i].toInt() xor keystreamBlock[ksOffset + i].toInt()).toByte()
            }
            ksOffset += chunk
            inPos += chunk
            outPos += chunk
            remaining -= chunk
        }
        return out
    }

    private fun incrementCounter() {
        for (i in 15 downTo 0) {
            val next = (counter[i].toInt() and 0xFF) + 1
            counter[i] = next.toByte()
            if ((next and 0x100) == 0) break
        }
    }
}

data class HandshakeResult(
    val dcId: Int,
    val isMedia: Boolean,
    val isTestDc: Boolean,
    val protoTagBytes: ByteArray,
    val protoInt: Int,
    val clientDecPrekeyAndIv: ByteArray,
)

class CryptoCtx(
    val cltDec: AesCtrStream,
    val cltEnc: AesCtrStream,
    val tgEnc: AesCtrStream,
    val tgDec: AesCtrStream,
)

object MtProtoCrypto {
    private val secureRandom = SecureRandom()
    private val ipv4Regex = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    private val reservedStarts = listOf(
        byteArrayOf(0x48, 0x45, 0x41, 0x44),
        byteArrayOf(0x50, 0x4F, 0x53, 0x54),
        byteArrayOf(0x47, 0x45, 0x54, 0x20),
        byteArrayOf(0xEE.toByte(), 0xEE.toByte(), 0xEE.toByte(), 0xEE.toByte()),
        byteArrayOf(0xDD.toByte(), 0xDD.toByte(), 0xDD.toByte(), 0xDD.toByte()),
        byteArrayOf(0x16, 0x03, 0x01, 0x02),
        byteArrayOf(0x4F, 0x50, 0x54, 0x49),
    )

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (part in parts) {
            md.update(part)
        }
        return md.digest()
    }

    fun tryHandshake(handshake: ByteArray, secret: ByteArray): HandshakeResult? {
        if (handshake.size != MtProtoConstants.HANDSHAKE_LEN) return null

        val prekeyAndIv = handshake.copyOfRange(
            MtProtoConstants.SKIP_LEN,
            MtProtoConstants.SKIP_LEN + MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )
        val decPrekey = prekeyAndIv.copyOfRange(0, MtProtoConstants.PREKEY_LEN)
        val decIv = prekeyAndIv.copyOfRange(
            MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )

        val decKey = sha256(decPrekey, secret)
        val decrypted = AesCtrStream(decKey, decIv).update(handshake)

        val protoInt = ByteBuffer.wrap(decrypted, MtProtoConstants.PROTO_TAG_POS, 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int

        if (protoInt != MtProtoConstants.PROTO_ABRIDGED_INT &&
            protoInt != MtProtoConstants.PROTO_INTERMEDIATE_INT &&
            protoInt != MtProtoConstants.PROTO_PADDED_INTERMEDIATE_INT
        ) {
            return null
        }

        val protoTagBytes = decrypted.copyOfRange(
            MtProtoConstants.PROTO_TAG_POS,
            MtProtoConstants.PROTO_TAG_POS + 4,
        )
        val dcIdx = ByteBuffer.wrap(decrypted, MtProtoConstants.DC_IDX_POS, 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .short
            .toInt()

        var dcId = abs(dcIdx)
        val isMedia = dcIdx < 0
        val isTestDc = dcId >= 10000
        if (isTestDc) {
            dcId -= 10000
        }
        if (dcId == 0) return null

        return HandshakeResult(
            dcId = dcId,
            isMedia = isMedia,
            isTestDc = isTestDc,
            protoTagBytes = protoTagBytes,
            protoInt = protoInt,
            clientDecPrekeyAndIv = prekeyAndIv,
        )
    }

    fun generateRelayInit(protoTagBytes: ByteArray, dcIdx: Short): ByteArray {
        require(protoTagBytes.size == 4)
        val rnd = ByteArray(MtProtoConstants.HANDSHAKE_LEN)
        while (true) {
            secureRandom.nextBytes(rnd)
            if ((rnd[0].toInt() and 0xFF) == 0xEF) continue
            if (reservedStarts.any { prefix ->
                    rnd[0] == prefix[0] && rnd[1] == prefix[1] && rnd[2] == prefix[2] && rnd[3] == prefix[3]
                }
            ) continue
            if (rnd[4] == 0.toByte() && rnd[5] == 0.toByte() && rnd[6] == 0.toByte() && rnd[7] == 0.toByte()) {
                continue
            }
            break
        }

        val encKey = rnd.copyOfRange(
            MtProtoConstants.SKIP_LEN,
            MtProtoConstants.SKIP_LEN + MtProtoConstants.PREKEY_LEN,
        )
        val encIv = rnd.copyOfRange(
            MtProtoConstants.SKIP_LEN + MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.SKIP_LEN + MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )

        val tailPlain = ByteArray(8)
        System.arraycopy(protoTagBytes, 0, tailPlain, 0, 4)
        ByteBuffer.wrap(tailPlain, 4, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(dcIdx)
        val randPad = ByteArray(2).also(secureRandom::nextBytes)
        tailPlain[6] = randPad[0]
        tailPlain[7] = randPad[1]

        val encryptedFull = AesCtrStream(encKey, encIv).update(rnd)
        val result = rnd.copyOf()
        for (i in 0 until 8) {
            val ksByte = encryptedFull[56 + i].toInt() xor rnd[56 + i].toInt()
            result[56 + i] = (tailPlain[i].toInt() xor ksByte).toByte()
        }
        return result
    }

    fun buildCryptoCtx(
        clientDecPrekeyIv: ByteArray,
        secret: ByteArray,
        relayInit: ByteArray,
    ): CryptoCtx {
        val cltDecPrekey = clientDecPrekeyIv.copyOfRange(0, MtProtoConstants.PREKEY_LEN)
        val cltDecIv = clientDecPrekeyIv.copyOfRange(
            MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )
        val cltDecKey = sha256(cltDecPrekey, secret)

        val cltEncPrekeyIv = clientDecPrekeyIv.reversedArray()
        val cltEncKey = sha256(cltEncPrekeyIv.copyOfRange(0, MtProtoConstants.PREKEY_LEN), secret)
        val cltEncIv = cltEncPrekeyIv.copyOfRange(
            MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )

        val cltDec = AesCtrStream(cltDecKey, cltDecIv)
        val cltEnc = AesCtrStream(cltEncKey, cltEncIv)
        cltDec.update(ByteArray(MtProtoConstants.HANDSHAKE_LEN))

        val relayPrekeyIv = relayInit.copyOfRange(
            MtProtoConstants.SKIP_LEN,
            MtProtoConstants.SKIP_LEN + MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )
        val relayEncKey = relayPrekeyIv.copyOfRange(0, MtProtoConstants.PREKEY_LEN)
        val relayEncIv = relayPrekeyIv.copyOfRange(
            MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )

        val relayDecPrekeyIv = relayPrekeyIv.reversedArray()
        val relayDecKey = relayDecPrekeyIv.copyOfRange(0, MtProtoConstants.PREKEY_LEN)
        val relayDecIv = relayDecPrekeyIv.copyOfRange(
            MtProtoConstants.PREKEY_LEN,
            MtProtoConstants.PREKEY_LEN + MtProtoConstants.IV_LEN,
        )

        val tgEnc = AesCtrStream(relayEncKey, relayEncIv)
        val tgDec = AesCtrStream(relayDecKey, relayDecIv)
        tgEnc.update(ByteArray(MtProtoConstants.HANDSHAKE_LEN))

        return CryptoCtx(
            cltDec = cltDec,
            cltEnc = cltEnc,
            tgEnc = tgEnc,
            tgDec = tgDec,
        )
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun generateRandomSecretHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytesToHex(bytes)
    }

    fun isValidSecretHex(raw: String): Boolean {
        val clean = secretPayload(raw)
        return clean.length == 32 && clean.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
    }

    fun normalizeSecretHex(raw: String): String {
        return if (isValidSecretHex(raw)) secretPayload(raw) else generateRandomSecretHex()
    }

    private fun secretPayload(raw: String): String {
        val clean = raw.trim().lowercase()
        // A 16-byte secret may itself begin with dd.
        return if (clean.length == 34) clean.removePrefix("dd") else clean
    }

    fun parseDcRedirects(raw: String): Map<Int, String> {
        val result = LinkedHashMap<Int, String>()
        val entries = raw.split(',', ';', '\n', ' ')
        for (token in entries) {
            val trimmed = token.trim()
            if (trimmed.isEmpty() || !trimmed.contains(':')) continue
            val parts = trimmed.split(':', limit = 2)
            val dc = parts[0].trim().toIntOrNull() ?: continue
            val ip = parts[1].trim()
            val match = ipv4Regex.matchEntire(ip) ?: continue
            val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it in 0..255 }) {
                result[dc] = ip
            }
        }
        return result
    }
}
