package xyz.d1n0.kasio.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WatchNameTest {
	private val packet = "23434153494F2047572D42353630302300000000".hexToByteArray()

	@Test
	fun parsesNullTerminatedName() {
		assertEquals("CASIO GW-B5600#", WatchName.fromPacket(packet).value)
	}

	@Test
	fun roundTripsNameWithZeroPadding() {
		assertContentEquals(packet, WatchName("CASIO GW-B5600#").packet)
	}

	@Test
	fun supportsMaximumLength() {
		val name = WatchName("1234567890123456789")

		assertEquals(20, name.packet.size)
		assertEquals(name, WatchName.fromPacket(name.packet))
	}

	@Test
	fun usesTheCasioCharacterSet() {
		val name = WatchName("¥ｱﾝ♪")

		assertContentEquals("2380B1DD8D".hexToByteArray() + ByteArray(15), name.packet)
		assertEquals(name, WatchName.fromPacket(name.packet))
	}

	@Test
	fun rejectsCharactersOutsideTheCharacterSet() {
		fun rejected(name: String) = assertFailsWith<UnsupportedCharactersException> { WatchName(name) }.characters

		assertEquals(listOf("ë"), rejected("Zoë"))
		assertEquals(listOf("腕", "時", "計"), rejected("腕時計"))
		assertEquals(listOf("’"), rejected("Dino’s"))
		assertEquals(listOf("🎂", "e\u0301"), rejected("🎂 Cafe\u0301"))
		assertEquals(listOf("👩\u200D💻", "é"), rejected("👩\u200D💻 é"))
	}

	/** Bytes the character set has no letter for read as ■, and the name can still be saved. */
	@Test
	fun readsUnknownBytesAsTheFallbackCharacter() {
		val name = WatchName.fromPacket("2341E3".hexToByteArray() + ByteArray(17))

		assertEquals("A■", name.value)
	}

	@Test
	fun acceptsEveryByteTheWatchCanReport() {
		for (byte in 0x00..0xFF) {
			val name = WatchName.fromPacket(byteArrayOf(0x23, byte.toByte()) + ByteArray(18))

			assertEquals(name, WatchName.fromPacket(name.packet))
		}
	}

	@Test
	fun rejectsInvalidNameAndPackets() {
		assertEquals(19, assertFailsWith<TextTooLongException> { WatchName("12345678901234567890") }.maxLength)
		assertFailsWith<IllegalArgumentException> { WatchName.fromPacket(packet.copyOf(19)) }
		assertFailsWith<IllegalArgumentException> {
			WatchName.fromPacket(packet.copyOf().also { it[0] = 0 })
		}
	}
}
