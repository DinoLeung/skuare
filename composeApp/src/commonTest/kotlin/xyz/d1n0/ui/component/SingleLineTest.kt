package xyz.d1n0.ui.component

import kotlin.test.Test
import kotlin.test.assertEquals

class SingleLineTest {
	@Test
	fun lineBreaksBecomeSpaces() = assertEquals("Tea at  four", "Tea\nat\r\nfour".toSingleLine())

	@Test
	fun otherTextStaysTheSame() = assertEquals("Tea at four", "Tea at four".toSingleLine())
}
