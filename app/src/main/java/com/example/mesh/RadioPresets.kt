package com.example.mesh

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** How a radio sends: only radios with the same first four hear each other. [cr]: 5 to 8, for 4/5 to 4/8. [repeat]: whether it passes on what it hears from others by itself. */
data class RadioTuning(val freqKhz: Long, val bandwidthHz: Long, val sf: Int, val cr: Int, val repeat: Boolean) {
    private fun thousandth(n: Long) = BigDecimal.valueOf(n, 3).stripTrailingZeros().toPlainString()
    val mhz get() = thousandth(freqKhz)
    val khz get() = thousandth(bandwidthHz)
    val text get() = "$mhz MHz · $khz kHz · SF$sf · CR$cr" + if (repeat) " · repeats for others" else ""

    companion object {
        val BANDWIDTHS = listOf(7800L, 10400, 15600, 20800, 31250, 41700, 62500, 125000, 250000, 500000)
        private fun thousand(t: String): Long? = t.trim().replace(',', '.').toBigDecimalOrNull()?.let { runCatching { it.movePointRight(3).longValueExact() }.getOrNull() }

        /** From what someone typed: MHz and kHz. Throws with what is wrong. */
        fun read(mhz: String, khz: String, sf: String, cr: String, repeat: Boolean): RadioTuning {
            val f = requireNotNull(thousand(mhz)?.takeIf { it in 150_000..2_500_000 }) { "The frequency is in MHz, such as 910.525" }
            val b = requireNotNull(thousand(khz)?.takeIf { it in BANDWIDTHS }) { "The bandwidth is one of " + BANDWIDTHS.joinToString { RadioTuning(0, it, 0, 0, false).khz } + " kHz" }
            val s = requireNotNull(sf.trim().toIntOrNull()?.takeIf { it in 5..12 }) { "The spreading factor is 5 to 12" }
            val c = requireNotNull(cr.trim().toIntOrNull()?.takeIf { it in 5..8 }) { "The coding rate is 5 to 8" }
            return RadioTuning(f, b, s, c, repeat)
        }
    }
}

data class RadioPreset(val name: String, val tuning: RadioTuning)

/** The off-grid settings of MeshCore, on which its firmware (protocol 9 or later) lets a companion radio repeat. From lib/models/radio_settings.dart of github.com/HDDen/meshcore-open. */
object RadioPresets {
    const val REPEAT_VERSION = 9
    val OFF_GRID = listOf(433_000L to "433", 869_495L to "869", 918_000L to "918").map { (f, n) -> RadioPreset("Off-grid $n", RadioTuning(f, 250_000, 11, 8, true)) }
    fun whereAllowed(p: RadioPreset) = when (p) {
        OFF_GRID[0] -> "Europe, for radios made for 433 MHz"
        OFF_GRID[1] -> "Europe, the UK"
        OFF_GRID[2] -> "The Americas, Australia, New Zealand"
        else -> ""
    }

    fun write(all: List<RadioPreset>): JSONArray = JSONArray(all.map { p -> p.tuning.let { JSONObject().put("name", p.name).put("khz", it.freqKhz).put("bw", it.bandwidthHz).put("sf", it.sf).put("cr", it.cr).put("repeat", it.repeat) } })
    fun read(a: JSONArray): List<RadioPreset> = (0 until a.length()).map { a.getJSONObject(it) }.map { RadioPreset(it.getString("name"), RadioTuning(it.getLong("khz"), it.getLong("bw"), it.getInt("sf"), it.getInt("cr"), it.optBoolean("repeat"))) }
}
