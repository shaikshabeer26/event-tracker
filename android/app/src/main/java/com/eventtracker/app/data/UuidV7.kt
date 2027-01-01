package com.eventtracker.app.data

import java.security.SecureRandom
import java.util.UUID

/**
 * RFC 9562 UUIDv7 generator (time-ordered unique IDs matching the FastAPI backend).
 */
object UuidV7 {
    private val random = SecureRandom()

    fun generate(): String {
        val timestampMs = System.currentTimeMillis()
        val randBytes = ByteArray(10)
        random.nextBytes(randBytes)

        var msb = (timestampMs and 0xFFFFFFFFFFFFL) shl 16
        val randA = ((randBytes[0].toInt() and 0x0F) shl 8) or (randBytes[1].toInt() and 0xFF)
        msb = msb or 0x7000L or randA.toLong()

        var lsb = 0L
        for (i in 2..9) {
            lsb = (lsb shl 8) or (randBytes[i].toLong() and 0xFFL)
        }
        lsb = (lsb and 0x3FFFFFFFFFFFFFFFL) or Long.MIN_VALUE

        return UUID(msb, lsb).toString()
    }
}
