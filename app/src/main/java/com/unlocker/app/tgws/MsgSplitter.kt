package com.unlocker.app.tgws

class MsgSplitter(private val protoInt: Int) {
    private val cipherBuf = ByteArrayBuffer()
    private val plainBuf = ByteArrayBuffer()
    private var disabled = false

    fun split(cipherChunk: ByteArray, plainChunk: ByteArray): List<ByteArray> {
        if (cipherChunk.isEmpty()) return emptyList()
        if (disabled) return listOf(cipherChunk)

        cipherBuf.append(cipherChunk)
        plainBuf.append(plainChunk)

        val parts = ArrayList<ByteArray>(4)
        var offset = 0
        val total = cipherBuf.size

        while (offset < total) {
            val packetLen = nextPacketLen(offset, total - offset) ?: break
            if (packetLen <= 0) {
                parts.add(cipherBuf.slice(offset, total - offset))
                offset = total
                disabled = true
                break
            }
            parts.add(cipherBuf.slice(offset, packetLen))
            offset += packetLen
        }

        if (offset > 0) {
            cipherBuf.consume(offset)
            plainBuf.consume(offset)
        }
        return parts
    }

    fun flush(): List<ByteArray> {
        if (cipherBuf.size == 0) return emptyList()
        val tail = cipherBuf.slice(0, cipherBuf.size)
        cipherBuf.clear()
        plainBuf.clear()
        return listOf(tail)
    }

    private fun nextPacketLen(offset: Int, avail: Int): Int? {
        if (avail <= 0) return null
        return when (protoInt) {
            MtProtoConstants.PROTO_ABRIDGED_INT -> nextAbridgedLen(offset, avail)
            MtProtoConstants.PROTO_INTERMEDIATE_INT,
            MtProtoConstants.PROTO_PADDED_INTERMEDIATE_INT -> nextIntermediateLen(offset, avail)
            else -> 0
        }
    }

    private fun nextAbridgedLen(offset: Int, avail: Int): Int? {
        val first = plainBuf.byteAt(offset)
        val payloadLen: Int
        val headerLen: Int
        if (first == 0x7F || first == 0xFF) {
            if (avail < 4) return null
            val b1 = plainBuf.byteAt(offset + 1)
            val b2 = plainBuf.byteAt(offset + 2)
            val b3 = plainBuf.byteAt(offset + 3)
            val words = b1 or (b2 shl 8) or (b3 shl 16)
            payloadLen = words * 4
            headerLen = 4
        } else {
            payloadLen = (first and 0x7F) * 4
            headerLen = 1
        }
        if (payloadLen <= 0) return 0
        val totalLen = headerLen + payloadLen
        if (avail < totalLen) return null
        return totalLen
    }

    private fun nextIntermediateLen(offset: Int, avail: Int): Int? {
        if (avail < 4) return null
        val b0 = plainBuf.byteAt(offset)
        val b1 = plainBuf.byteAt(offset + 1)
        val b2 = plainBuf.byteAt(offset + 2)
        val b3 = plainBuf.byteAt(offset + 3)
        val rawLen = b0 or (b1 shl 8) or (b2 shl 16) or ((b3 and 0x7F) shl 24)
        if (rawLen <= 0) return 0
        val totalLen = 4 + rawLen
        if (avail < totalLen) return null
        return totalLen
    }

    private class ByteArrayBuffer {
        private var buf = ByteArray(8192)
        var size: Int = 0
            private set

        fun append(data: ByteArray) {
            ensureCapacity(size + data.size)
            System.arraycopy(data, 0, buf, size, data.size)
            size += data.size
        }

        fun byteAt(index: Int): Int = buf[index].toInt() and 0xFF

        fun slice(offset: Int, length: Int): ByteArray =
            buf.copyOfRange(offset, offset + length)

        fun consume(count: Int) {
            if (count >= size) {
                size = 0
            } else {
                System.arraycopy(buf, count, buf, 0, size - count)
                size -= count
            }
        }

        fun clear() {
            size = 0
        }

        private fun ensureCapacity(needed: Int) {
            if (needed <= buf.size) return
            var newCap = buf.size * 2
            while (newCap < needed) newCap *= 2
            buf = buf.copyOf(newCap)
        }
    }
}
