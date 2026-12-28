package com.controltv.remote.link

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The number both screens show while pairing. The TV commits to its random value before it sees the phone's, so
 * someone in the middle cannot steer both screens to the same number; they get one blind guess in a million.
 */
object PairingCode {
    const val NONCE = 16
    const val COMMITMENT = 32

    fun nonce() = ByteArray(NONCE).also(SecureRandom()::nextBytes)

    fun commit(tv: ByteArray, phone: ByteArray, tvNonce: ByteArray) = hash("control-tv commit 1", tv, phone, tvNonce)

    fun matches(commitment: ByteArray, tv: ByteArray, phone: ByteArray, tvNonce: ByteArray) =
        MessageDigest.isEqual(commitment, commit(tv, phone, tvNonce))

    fun code(tv: ByteArray, phone: ByteArray, phoneNonce: ByteArray, tvNonce: ByteArray): String {
        val h = hash("control-tv code 1", tv, phone, phoneNonce, tvNonce)
        val number = h.take(6).fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xFF) } % 1_000_000
        return "%06d".format(number).let { "${it.take(3)} ${it.drop(3)}" }
    }

    private fun hash(label: String, vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").run {
        (listOf(label.toByteArray()) + parts).forEach { update(it.size.toByte()); update(it) }
        digest()
    }
}
