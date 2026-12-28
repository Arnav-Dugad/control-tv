package com.controltv.remote

import com.controltv.remote.link.PairingCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCodeTest {
    private val tv = ByteArray(32) { 1 }
    private val phone = ByteArray(32) { 2 }
    private val stranger = ByteArray(32) { 3 }
    private val tvNonce = ByteArray(PairingCode.NONCE) { 4 }
    private val phoneNonce = ByteArray(PairingCode.NONCE) { 5 }

    @Test fun `both screens show the same six digits`() {
        val code = PairingCode.code(tv, phone, phoneNonce, tvNonce)
        assertTrue(code, Regex("\\d{3} \\d{3}").matches(code))
        assertEquals(code, PairingCode.code(tv.copyOf(), phone.copyOf(), phoneNonce.copyOf(), tvNonce.copyOf()))
    }

    @Test fun `someone in the middle changes the number`() {
        val seenByPhone = PairingCode.code(stranger, phone, phoneNonce, tvNonce)
        val seenByTv = PairingCode.code(tv, stranger, phoneNonce, tvNonce)
        assertNotEquals(seenByPhone, seenByTv)
    }

    @Test fun `the TV cannot change its random value after committing`() {
        val commitment = PairingCode.commit(tv, phone, tvNonce)
        assertTrue(PairingCode.matches(commitment, tv, phone, tvNonce))
        assertFalse(PairingCode.matches(commitment, tv, phone, phoneNonce))
        assertFalse(PairingCode.matches(commitment, stranger, phone, tvNonce))
    }

    @Test fun `random values differ every time`() {
        assertEquals(PairingCode.NONCE, PairingCode.nonce().size)
        assertFalse(PairingCode.nonce().contentEquals(PairingCode.nonce()))
    }
}
