package com.controltv.remote

import com.controltv.remote.data.Quality
import com.controltv.remote.data.Sound
import com.controltv.remote.net.AddressPolicy
import com.controltv.remote.net.AddressPolicy.Route
import com.controltv.remote.scrcpy.ControlMessage
import com.controltv.remote.scrcpy.ScrcpySession
import com.controltv.remote.scrcpy.StreamPacket
import com.controltv.remote.scrcpy.TvApp
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest

class ProtocolTest {
    private fun route(ip: String) = AddressPolicy.classify(InetAddress.getByName(ip))

    @Test fun onlyPrivateAndTailscaleAddressesAreAllowed() {
        listOf("192.168.1.20", "10.0.2.2", "172.16.0.1", "172.31.255.1", "169.254.1.1", "fe80::1", "fd00::5", "::1")
            .forEach { assertEquals(it, Route.LOCAL, route(it)) }
        listOf("100.64.0.1", "100.127.255.254", "fd7a:115c:a1e0::1").forEach { assertEquals(it, Route.TAILSCALE, route(it)) }
        listOf("8.8.8.8", "100.63.0.1", "100.128.0.1", "172.15.0.1", "172.32.0.1", "192.169.0.1", "2001:4860:4860::8888", "0.0.0.0")
            .forEach { assertEquals(it, Route.PUBLIC, route(it)) }
        assertNull(AddressPolicy.pick(listOf(InetAddress.getByName("8.8.8.8"))))
    }

    @Test fun shippedServerIsTheOfficialBuild() {
        val hash = MessageDigest.getInstance("SHA-256").digest(File("src/main/assets/${ScrcpySession.SERVER_ASSET}").readBytes())
        assertEquals(ScrcpySession.SERVER_SHA256, hash.joinToString("") { "%02x".format(it) })
    }

    @Test fun keyMessage() = with(DataInputStream(ControlMessage.key(0, 23, 2).bytes.inputStream())) {
        assertEquals(0, readUnsignedByte()); assertEquals(0, readUnsignedByte())
        assertEquals(23, readInt()); assertEquals(2, readInt()); assertEquals(0, readInt()); assertEquals(0, available())
    }

    @Test fun touchMessage() = with(DataInputStream(ControlMessage.touch(0, 100, 200, 1280, 720).bytes.inputStream())) {
        assertEquals(2, readUnsignedByte()); assertEquals(0, readUnsignedByte()); assertEquals(-2L, readLong())
        assertEquals(100, readInt()); assertEquals(200, readInt())
        assertEquals(1280, readUnsignedShort()); assertEquals(720, readUnsignedShort()); assertEquals(0xFFFF, readUnsignedShort())
        assertEquals(0, readInt()); assertEquals(0, readInt()); assertEquals(0, available())
    }

    @Test fun textChoosesTypingOrClipboard() {
        val ascii = ControlMessage.text("a".repeat(301))
        assertEquals(listOf(305, 6), ascii.map { it.bytes.size })
        assertEquals(1, ascii[0].bytes[0].toInt())
        val unicode = ControlMessage.text("žluť").single().bytes
        assertEquals(9, unicode[0].toInt())
        assertEquals("žluť", String(unicode, 14, unicode.size - 14))
    }

    @Test fun startAppMessage() = assertArrayEquals(byteArrayOf(16, 3) + "a.b".toByteArray(), ControlMessage.startApp("a.b").bytes)

    @Test fun oldFingerMovesAreDroppedButNotDownOrUp() {
        val m = listOf(0, 2, 2, 2, 1).mapIndexed { i, a -> ControlMessage.touch(a, i, 0, 10, 10) }
        assertEquals(listOf(m[0], m[3], m[4]), ControlMessage.coalesce(m))
    }

    @Test fun readsStreamPackets() {
        val b = Buffer().writeInt(Int.MIN_VALUE).writeInt(1280).writeInt(720)
        b.writeLong(1L shl 62).writeInt(2).writeByte(7).writeByte(8)
        b.writeLong((1L shl 61) or 1234L).writeInt(1).writeByte(9)
        assertEquals(StreamPacket.Session(1280, 720), StreamPacket.read(b))
        val config = StreamPacket.read(b) as StreamPacket.Media
        assertTrue(config.isConfig); assertFalse(config.isKey); assertArrayEquals(byteArrayOf(7, 8), config.data)
        val key = StreamPacket.read(b) as StreamPacket.Media
        assertTrue(key.isKey); assertFalse(key.isConfig); assertEquals(1234L, key.ptsUs)
        assertThrows(IOException::class.java) { StreamPacket.read(Buffer().writeLong(0).writeInt(Int.MAX_VALUE)) }
    }

    @Test fun parsesAppList() {
        val long = "An app with a very long name indeed"
        val out = "[server] INFO: x\nList of apps:\n * Settings                       com.android.tv.settings\n" +
            " - YouTube Kids                   com.google.yt.kids\n - $long\n                                  org.example.longname\n"
        assertEquals(
            listOf(TvApp(long, "org.example.longname", false), TvApp("Settings", "com.android.tv.settings", true), TvApp("YouTube Kids", "com.google.yt.kids", false)),
            TvApp.parse(out),
        )
    }

    @Test fun soundOptions() {
        fun args(s: Sound) = ScrcpySession.arguments(1, ScrcpySession.Config(true, Quality.BALANCED, s))
        assertTrue("audio=false" in args(Sound.OFF))
        assertTrue("audio_source=output" in args(Sound.PHONE))
        assertTrue("audio_dup=true" in args(Sound.BOTH))
        assertEquals("scid=00000001", args(Sound.OFF)[0])
    }

    @Test fun liveTypingSendsOnlyTheDifference() {
        assertEquals(TextEdit(0, "c"), TextEdit.between("ab", "abc"))
        assertEquals(TextEdit(2, ""), TextEdit.between("abcd", "ab"))
        assertEquals(TextEdit(2, "he "), TextEdit.between("teh", "the "))
        assertEquals(TextEdit(1, "\uD83D\uDE01"), TextEdit.between("a\uD83D\uDE00", "a\uD83D\uDE01"))
        assertEquals(TextEdit(0, ""), TextEdit.between("same", "same"))
    }

    @Test fun setupAcceptsAddressWithOrWithoutPort() {
        assertEquals("100.1.2.3" to 5555, com.controltv.remote.ui.splitPort("100.1.2.3"))
        assertEquals("100.1.2.3" to 37123, com.controltv.remote.ui.splitPort("100.1.2.3:37123"))
        assertEquals("fd7a:115c:a1e0::1" to 5555, com.controltv.remote.ui.splitPort("fd7a:115c:a1e0::1"))
    }

    @Test fun `only a higher version counts as an update`() {
        assertTrue(Updater.isNewer("1.10", "1.9"))
        assertTrue(Updater.isNewer("1.1.1", "1.1"))
        assertFalse(Updater.isNewer("1.1", "1.1.0"))
        assertFalse(Updater.isNewer("1.0", "1.1"))
        assertFalse(Updater.isNewer("2.0-beta", "1.1"))
    }
}
