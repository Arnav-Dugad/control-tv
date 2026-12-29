package com.controltv.remote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.controltv.remote.data.GridKey
import com.controltv.remote.data.Hand
import com.controltv.remote.data.RemoteLayout
import com.controltv.remote.data.Section
import com.controltv.remote.scrcpy.ControlMessage
import com.controltv.remote.ui.Zoom
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream

class RemoteTest {
    @Test fun layoutSurvivesSaving() {
        val mine = RemoteLayout(listOf(Section.APPS, Section.PAD, Section.PLAYING, Section.KEYS), setOf(Section.APPS), listOf(GridKey.MORE, GridKey.MUTE), Hand.LEFT)
        assertEquals(mine, RemoteLayout.decode(mine.encode()))
        assertEquals(RemoteLayout(), RemoteLayout.decode(RemoteLayout().encode()))
        assertEquals(listOf(Section.PAD, Section.PLAYING, Section.KEYS), mine.visible)
    }

    @Test fun layoutFromAnotherVersionStaysUsable() {
        assertEquals(RemoteLayout(), RemoteLayout.decode(null))
        assertEquals(RemoteLayout(), RemoteLayout.decode("nonsense"))
        val odd = RemoteLayout.decode("KEYS,FUTURE,KEYS|FUTURE|HOME,FUTURE,HOME|THIRD")
        assertEquals(listOf(Section.KEYS, Section.PAD, Section.PLAYING, Section.APPS), odd.sections)
        assertEquals(emptySet<Section>(), odd.hidden)
        assertEquals(listOf(GridKey.HOME, GridKey.MORE), odd.keys) // the way back is never lost
        assertEquals(Hand.BOTH, odd.hand)
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        val size = Size(1000f, 600f)
        val zoom = Zoom()
        val at = Offset(700f, 200f)
        val before = zoom.toPicture(at, size)
        assertEquals(at, before)
        zoom.by(2.5f, at, Offset.Zero, size)
        val after = zoom.toPicture(at, size)
        assertEquals(before.x, after.x, 0.01f); assertEquals(before.y, after.y, 0.01f)
        assertTrue(zoom.on)
    }

    @Test fun zoomNeverShowsBeyondTheEdge() {
        val size = Size(1000f, 600f)
        val zoom = Zoom()
        zoom.by(3f, Offset(10f, 10f), Offset.Zero, size)
        repeat(5) { zoom.by(1f, Offset(500f, 300f), Offset(4000f, -4000f), size) }
        listOf(Offset.Zero, Offset(1000f, 600f)).forEach {
            val p = zoom.toPicture(it, size)
            assertTrue("$p", p.x in -0.01f..1000.01f && p.y in -0.01f..600.01f)
        }
        zoom.by(100f, Offset(5f, 5f), Offset.Zero, size); assertEquals(Zoom.MAX, zoom.scale)
        zoom.by(0.001f, Offset(5f, 5f), Offset.Zero, size); assertEquals(1f, zoom.scale); assertEquals(0f, zoom.pan.getDistance())
    }

    @Test fun mouseMessages() {
        with(DataInputStream(ControlMessage.plugMouse().bytes.inputStream())) {
            assertEquals(12, readUnsignedByte()); assertEquals(2, readUnsignedShort()); readUnsignedShort(); readUnsignedShort()
            assertEquals("Control TV pointer", String(ByteArray(readUnsignedByte()).also(::readFully)))
            assertEquals(readUnsignedShort(), available())
        }
        // Position is little-endian, as USB has it.
        assertArrayEquals(byteArrayOf(13, 0, 2, 0, 6, 1, 44, 1, -2, -1, -3), ControlMessage.mouse(300, -2, true, -3).bytes)
        assertArrayEquals(byteArrayOf(14, 0, 2), ControlMessage.unplugMouse().bytes)
    }
}
