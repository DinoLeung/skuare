package xyz.d1n0.ui.component

/** `singleLine` stops the Enter key but not pasted line breaks. The length stays, so the cursor does too. */
fun String.toSingleLine(): String = replace('\n', ' ').replace('\r', ' ')
