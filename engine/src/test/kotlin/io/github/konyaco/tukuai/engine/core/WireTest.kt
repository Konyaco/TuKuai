package io.github.konyaco.tukuai.engine.core

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class WireTest {
    @Test
    fun `round trips primitives and collections`() {
        val data = WireWriter()
            .int(42)
            .long(-99L)
            .bool(true)
            .string("tukuai")
            .bytes(byteArrayOf(1, 2, 3))
            .ints(listOf(10, 20, 30))
            .list(listOf("a", "b")) { string(it) }
            .nullable<String>(null) { string(it) }
            .nullable("ok") { string(it) }
            .toByteArray()

        val reader = WireReader(data)
        assertEquals(42, reader.int())
        assertEquals(-99L, reader.long())
        assertEquals(true, reader.bool())
        assertEquals("tukuai", reader.string())
        assertArrayEquals(byteArrayOf(1, 2, 3), reader.bytes())
        assertEquals(listOf(10, 20, 30), reader.ints())
        assertEquals(listOf("a", "b"), reader.list { string() })
        assertNull(reader.nullable { string() })
        assertEquals("ok", reader.nullable { string() })
    }

    @Test
    fun `rejects length exceeding remaining bytes without allocating`() {
        val claimedLarge = WireWriter().int(1 shl 20).toByteArray()
        assertThrows(WireFormatException::class.java) { WireReader(claimedLarge).bytes() }
        assertThrows(WireFormatException::class.java) { WireReader(claimedLarge).ints() }
        assertThrows(WireFormatException::class.java) { WireReader(claimedLarge).list { bool() } }

        // Claims 2 ints (8 bytes needed) with only 7 trailing bytes.
        val shortInts = WireWriter().int(2).int(123).bool(false).bool(false).bool(false).toByteArray()
        assertThrows(WireFormatException::class.java) { WireReader(shortInts).ints() }
    }

    @Test
    fun `rejects negative and oversized lengths`() {
        val negative = WireWriter().int(-1).toByteArray()
        assertThrows(WireFormatException::class.java) { WireReader(negative).bytes() }
        assertThrows(WireFormatException::class.java) { WireReader(negative).ints() }
        assertThrows(WireFormatException::class.java) { WireReader(negative).list { bool() } }

        val tooBig = WireWriter().int((1 shl 20) + 1).toByteArray()
        assertThrows(WireFormatException::class.java) { WireReader(tooBig).bytes() }
    }
}
