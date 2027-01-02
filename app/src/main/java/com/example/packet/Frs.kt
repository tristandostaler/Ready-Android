package com.example.packet

/**
 * Packets for the FRS and GMRS channels. What the rules ask of data there, in the US (47 CFR 95.1787) and Canada (RSS-210, annex E): a person starts each transmission, it lasts at most one second, and there are 30 seconds
 * between two. So packets are short and few, and nothing goes out by itself: no confirmations, no second tries, no position every few minutes. Only [SPACING] and [MAX_MS] keep that; do not widen them.
 */
object Frs {
    /** In place of a call sign, which nobody needs or has here. Without a digit, so that it is not taken for someone's. */
    const val FROM = "RDYFRS"
    /** How long the modem keys the radio before the data, in steps of 10 ms (KISS "TXDELAY"), here and as the modems have it at first. */
    const val TX_DELAY = 25
    const val TX_DELAY_USUAL = 30
    const val MAX_MS = 1000
    /** From one packet to the next, in milliseconds: the modem may hold one back a moment while the channel is in use. */
    const val SPACING = 35_000L
    /** More never fits. */
    const val MAX_INFO = 100
    /** To switch the transmitter on and off. */
    private const val KEYING_MS = 50
    private const val BITS_PER_MS = 1.2

    fun frame(info: ByteArray) = Ax25Frame(FROM, FamilyPacket.TO, emptyList(), info).bytes()

    /** How long a frame is on the air. After five ones in a row the modem adds a zero, so that depends on what it says. */
    fun millis(frame: ByteArray): Int {
        var bits = 0
        var ones = 0
        for (b in frame) for (i in 0..7) {
            bits++
            if (b.toInt() shr i and 1 == 0) ones = 0 else if (++ones == 5) { bits++; ones = 0 }
        }
        // The checksum with the most zeros it can need, and three flags at the end.
        return Math.ceil((bits + 16 + 4 + 24) / BITS_PER_MS).toInt() + TX_DELAY * 10 + KEYING_MS
    }
    fun fits(info: ByteArray) = millis(frame(info)) <= MAX_MS

    /** How many packets a message takes; null when it is too long. */
    fun parts(from: String, to: String?, text: String): Int? = runCatching { FamilyPacket.message("00".repeat(16), from, to, System.currentTimeMillis() / 1000, text, short = true).size }.getOrNull()
}
