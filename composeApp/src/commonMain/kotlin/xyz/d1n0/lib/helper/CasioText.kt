package xyz.d1n0.lib.helper

import xyz.d1n0.lib.constant.fallbackByte

fun String.toCasioCharacters(): String =
	uppercase()
		.map { plainForms[it] ?: it }
		.filter { it.code >= 0x20 && it.code != DELETE && it.toCasioByte() != fallbackByte }
		.joinToString("")

fun String.toCasioText(maxLength: Int): String =
	toCasioCharacters()
		.trim()
		.take(maxLength)
		.trimEnd()

private const val DELETE = 0x7F

private val plainForms: Map<Char, Char> = listOf(
	'A' to "ÀÁÂÃÄÅĀĂĄ",
	'C' to "ÇĆČ",
	'D' to "ĎĐ",
	'E' to "ÈÉÊËĒĖĘĚ",
	'G' to "Ğ",
	'I' to "ÌÍÎÏĪĮİ",
	'L' to "ŁĽ",
	'N' to "ÑŃŇ",
	'O' to "ÒÓÔÕÖØŌŐ",
	'R' to "ŘŔ",
	'S' to "ŚŞŠȘ",
	'T' to "ŤȚŢ",
	'U' to "ÙÚÛÜŪŮŰŲ",
	'Y' to "ÝŸ",
	'Z' to "ŹŻŽ",
	'\'' to "‘’",
	'"' to "“”",
	'-' to "–—",
	' ' to " \n\t",
).flatMap { (plain, forms) -> forms.map { it to plain } }.toMap()
