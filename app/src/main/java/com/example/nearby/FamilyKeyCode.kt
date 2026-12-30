package com.example.nearby

/** The family's key as a QR code, for another phone of the family to scan. It is as secret as the key itself. */
object FamilyKeyCode {
    private const val PREFIX = "ready-family:"

    fun of(key: String) = PREFIX + key

    /** The key in a scanned code; null when it is any other code. */
    fun parse(text: String): String? = Regex("$PREFIX([0-9a-f]{32})", RegexOption.IGNORE_CASE).matchEntire(text.trim())?.groupValues?.get(1)?.lowercase()
}
