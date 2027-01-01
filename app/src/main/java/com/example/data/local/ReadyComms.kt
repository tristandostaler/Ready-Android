package com.example.data.local

import com.example.data.model.ReadyContact
import com.example.data.model.ReadyRadioChannel
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * CHIRP CSV import/export, contact export formats and the standard US channel list, ported from the
 * Hub (server/chirp.mjs, server/contacts-export.mjs, shared/calculators.mjs) so they work offline.
 */
object ReadyChirp {
    val COLUMNS = listOf(
        "Location", "Name", "Frequency", "Duplex", "Offset", "Tone", "rToneFreq", "cToneFreq", "DtcsCode", "DtcsPolarity",
        "RxDtcsCode", "CrossMode", "Mode", "TStep", "Skip", "Power", "Comment", "URCALL", "RPT1CALL", "RPT2CALL", "DVCODE"
    )
    val MODES = listOf("FM", "NFM", "AM", "USB", "LSB", "CW", "DIG")
    val DUPLEX = listOf("", "+", "-", "split", "off")
    val TONE_MODES = listOf("", "Tone", "TSQL", "DTCS")
    val SERVICES = listOf("FRS", "GMRS", "MURS", "Amateur", "NOAA", "CB", "Marine", "Scanner", "Other")

    /** Which service a frequency (MHz) most likely belongs to (US allocations). */
    fun serviceFor(mhz: Double): String {
        val f = mhz
        return when {
            f in 462.55..467.725 -> "GMRS"
            listOf(151.82, 151.88, 151.94, 154.57, 154.6).any { abs(it - f) < 0.0005 } -> "MURS"
            f in 162.4..162.55 -> "NOAA"
            f in 26.965..27.405 -> "CB"
            f in 156.0..162.025 -> "Marine"
            f in 1.8..29.7 || f in 50.0..54.0 || f in 144.0..148.0 || f in 222.0..225.0 ||
                f in 420.0..450.0 || f in 902.0..928.0 || f in 1240.0..1300.0 -> "Amateur"
            else -> "Other"
        }
    }

    internal fun csvLine(values: List<Any?>, guardFormulas: Boolean = false): String = values.joinToString(",") { v ->
        var s = v?.toString() ?: ""
        if (guardFormulas && s.isNotEmpty() && s[0] in "=+-@\t\r" && !Regex("^[+-]?[\\d\\s().+-]+$").matches(s)) s = "'$s"
        if (s.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    /** Splits CSV text into rows of fields (quotes, commas and newlines inside quotes). */
    fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var q = false
        val s = text.removePrefix("\uFEFF")
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (q) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { field.append('"'); i++ } else q = false
                } else field.append(c)
            } else when (c) {
                '"' -> q = true
                ',' -> { row.add(field.toString()); field.clear() }
                '\n', '\r' -> {
                    if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                    row.add(field.toString()); field.clear()
                    if (row.any { it.isNotEmpty() }) rows.add(row)
                    row = mutableListOf()
                }
                else -> field.append(c)
            }
            i++
        }
        row.add(field.toString())
        if (row.any { it.isNotEmpty() }) rows.add(row)
        return rows
    }

    private fun step(mhz: Double): String {
        val hz = (mhz * 1e6).roundToLong()
        return if (hz % 5000 == 0L) "5.00" else if (hz % 6250 == 0L) "6.25" else "2.50"
    }

    private fun dcs(n: Int?): String = (n?.takeIf { it > 0 } ?: 23).toString().padStart(3, '0')

    /** The channel plan as a CHIRP CSV file (CRLF line endings, as CHIRP writes them). Channels are numbered from 1: many radios have no channel 0. */
    fun export(channels: List<ReadyRadioChannel>): String {
        val lines = mutableListOf(COLUMNS.joinToString(","))
        channels.forEachIndexed { i, c ->
            val tone = String.format(Locale.US, "%.1f", c.tone?.takeIf { it > 0 } ?: 88.5)
            val values = mapOf(
                "Location" to i + 1, "Name" to c.name.take(16), "Frequency" to String.format(Locale.US, "%.6f", c.mhz),
                "Duplex" to c.duplex.takeIf { it in DUPLEX }.orEmpty(), "Offset" to String.format(Locale.US, "%.6f", c.offsetMhz),
                "Tone" to c.toneMode.takeIf { it in TONE_MODES }.orEmpty(), "rToneFreq" to tone, "cToneFreq" to tone,
                "DtcsCode" to dcs(c.dtcs), "DtcsPolarity" to "NN", "RxDtcsCode" to dcs(c.dtcs), "CrossMode" to "Tone->Tone",
                "Mode" to c.mode.ifBlank { "FM" }, "TStep" to step(c.mhz), "Skip" to "", "Power" to "",
                "Comment" to listOf(c.purpose, c.notes).filter { it.isNotBlank() }.joinToString(" · ").replace(Regex("[\\r\\n]+"), " ").take(200),
                "URCALL" to "", "RPT1CALL" to "", "RPT2CALL" to "", "DVCODE" to ""
            )
            lines.add(csvLine(COLUMNS.map { values[it] }))
        }
        return lines.joinToString("\r\n") + "\r\n"
    }

    /** Reads a CHIRP CSV into radio_channels payloads (not saved). Throws with a readable message. */
    fun parse(text: String): List<JSONObject> {
        val rows = parseCsv(text)
        require(rows.isNotEmpty()) { "The file is empty" }
        val head = rows[0].map { it.trim().lowercase() }
        require("frequency" in head) { "Not a CHIRP CSV file: it has no \"Frequency\" column" }
        fun at(r: List<String>, name: String): String {
            val i = head.indexOf(name.lowercase())
            return if (i >= 0) r.getOrNull(i).orEmpty().trim() else ""
        }
        val out = mutableListOf<JSONObject>()
        for (r in rows.drop(1)) {
            val mhz = at(r, "Frequency").toDoubleOrNull() ?: continue
            if (mhz <= 0 || mhz.isNaN()) continue
            val toneMode = TONE_MODES.firstOrNull { it.equals(at(r, "Tone"), ignoreCase = true) } ?: ""
            val toneHz = (if (toneMode == "TSQL") at(r, "cToneFreq") else at(r, "rToneFreq")).toDoubleOrNull()
            val mode = MODES.firstOrNull { it == at(r, "Mode").uppercase() } ?: "FM"
            val duplex = DUPLEX.firstOrNull { it == at(r, "Duplex").lowercase() } ?: ""
            out.add(JSONObject().apply {
                put("name", at(r, "Name").ifBlank { String.format(Locale.US, "%.4f", mhz) })
                put("mhz", (mhz * 1e6).roundToLong() / 1e6)
                put("duplex", duplex)
                put("offset_mhz", at(r, "Offset").toDoubleOrNull() ?: 0.0)
                put("tone_mode", toneMode)
                put("tone", if ((toneMode == "Tone" || toneMode == "TSQL") && toneHz != null && toneHz > 0) toneHz else JSONObject.NULL)
                put("dtcs", if (toneMode == "DTCS") at(r, "DtcsCode").toIntOrNull()?.takeIf { it > 0 } ?: JSONObject.NULL else JSONObject.NULL)
                put("mode", mode)
                put("service", serviceFor(mhz))
                put("notes", at(r, "Comment").ifBlank { null } ?: JSONObject.NULL)
            })
        }
        return out
    }
}

/** A channel from the standard US reference list (FRS/GMRS, MURS, NOAA, CB, marine, ham calling). */
data class RadioPreset(
    val group: String,
    val channel: String,
    val mhz: Double,
    val mode: String = "FM",
    val duplex: String = "",
    val offset: Double = 0.0,
    val rxOnly: Boolean = false,
    val note: String = ""
) {
    val shortName: String
        get() = when (group) {
            "FRS/GMRS" -> "GMRS$channel"
            "GMRS repeater" -> channel
            "MURS" -> "MURS$channel"
            "NOAA weather" -> channel
            "CB" -> "CB$channel"
            "Marine VHF" -> "MAR$channel"
            else -> channel.replace(Regex("\\s+calling$"), "").replace(Regex("\\s+"), "").uppercase(Locale.US)
        }.take(8)

    val service: String
        get() = mapOf(
            "FRS/GMRS" to "GMRS", "GMRS repeater" to "GMRS", "MURS" to "MURS", "NOAA weather" to "NOAA",
            "CB" to "CB", "Marine VHF" to "Marine", "Amateur" to "Amateur"
        )[group] ?: "Other"

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", shortName)
        put("mhz", mhz)
        put("mode", mode)
        put("service", service)
        put("duplex", if (rxOnly) "off" else duplex)
        put("offset_mhz", offset)
        put("notes", note.ifBlank { null } ?: JSONObject.NULL)
    }

    companion object {
        private val FRS_GMRS_MHZ = listOf(
            462.5625, 462.5875, 462.6125, 462.6375, 462.6625, 462.6875, 462.7125, 467.5625, 467.5875, 467.6125, 467.6375, 467.6625, 467.6875, 467.7125,
            462.55, 462.575, 462.6, 462.625, 462.65, 462.675, 462.7, 462.725
        )
        private val CB_MHZ = listOf(
            26.965, 26.975, 26.985, 27.005, 27.015, 27.025, 27.035, 27.055, 27.065, 27.075, 27.085, 27.105, 27.115, 27.125, 27.135, 27.155, 27.165, 27.175, 27.185, 27.205,
            27.215, 27.225, 27.255, 27.235, 27.245, 27.265, 27.275, 27.285, 27.295, 27.305, 27.315, 27.325, 27.335, 27.345, 27.355, 27.365, 27.375, 27.385, 27.395, 27.405
        )

        val ALL: List<RadioPreset> by lazy {
            buildList {
                FRS_GMRS_MHZ.forEachIndexed { i, f ->
                    val c = i + 1
                    val frsW = if (c in 8..14) "0.5" else "2"
                    val gmrsW = if (c >= 15) "50" else if (c <= 7) "5" else "0.5"
                    val extra = (if (c == 20) " · often used as a travel / emergency channel (tone 141.3)" else "") +
                        (if (c >= 15) " · GMRS repeater output" else "")
                    add(RadioPreset("FRS/GMRS", c.toString(), f, "NFM", note = "FRS $frsW W · GMRS $gmrsW W$extra"))
                }
                (15..22).forEach { c ->
                    add(RadioPreset("GMRS repeater", "RP$c", FRS_GMRS_MHZ[c - 1], "FM", "+", 5.0,
                        note = "Listen on the output, transmit 5 MHz up; needs the repeater's tone. GMRS license required."))
                }
                listOf(Triple(1, 151.82, "NFM"), Triple(2, 151.88, "NFM"), Triple(3, 151.94, "NFM"), Triple(4, 154.57, "FM"), Triple(5, 154.6, "FM"))
                    .forEach { (c, f, m) -> add(RadioPreset("MURS", c.toString(), f, m, note = "No license in the US, 2 W")) }
                listOf(162.4, 162.425, 162.45, 162.475, 162.5, 162.525, 162.55).forEachIndexed { i, f ->
                    add(RadioPreset("NOAA weather", "WX${i + 1}", f, "FM", rxOnly = true, note = "Receive only; find your local transmitter on weather.gov/nwr"))
                }
                CB_MHZ.forEachIndexed { i, f ->
                    val n = i + 1
                    add(RadioPreset("CB", n.toString(), f, "AM", note = when (n) { 9 -> "Emergency channel"; 19 -> "Highway / trucker channel"; else -> "" }))
                }
                add(RadioPreset("Marine VHF", "16", 156.8, note = "Distress, safety and calling"))
                add(RadioPreset("Marine VHF", "9", 156.45, note = "Recreational calling"))
                add(RadioPreset("Amateur", "2 m calling", 146.52, note = "National simplex calling frequency (license required)"))
                add(RadioPreset("Amateur", "70 cm calling", 446.0, note = "National simplex calling frequency (license required)"))
                add(RadioPreset("Amateur", "6 m calling", 52.525, note = "FM simplex calling (license required)"))
                add(RadioPreset("Amateur", "1.25 m calling", 223.5, note = "Simplex calling (license required)"))
                add(RadioPreset("Amateur", "10 m FM calling", 29.6, note = "License required"))
            }
        }

        val GROUPS: List<String> get() = ALL.map { it.group }.distinct()
    }
}

/** Contacts as vCard, CSV, Google CSV, text, Markdown or JSON (same output as the Hub's export). */
object ReadyContactExport {
    data class Format(val key: String, val label: String, val ext: String, val mime: String, val suffix: String = "")

    val FORMATS = listOf(
        Format("vcf", "vCard (.vcf) — phones & address books", "vcf", "text/vcard"),
        Format("csv", "CSV, all fields", "csv", "text/csv"),
        Format("google", "Google / Outlook CSV", "csv", "text/csv", "-google"),
        Format("txt", "Plain text", "txt", "text/plain"),
        Format("md", "Markdown", "md", "text/markdown"),
        Format("json", "JSON", "json", "application/json")
    )

    private const val BOM = "\uFEFF"
    val CSV_FIELDS = listOf("name", "role", "relation", "phone", "alt_phone", "email", "address", "radio", "is_ice", "notes")

    private fun roleLabel(r: String) = r.ifBlank { "other" }.replace("-", " ")

    fun splitName(name: String): Pair<String, String> {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size < 2) return (parts.firstOrNull() ?: "") to ""
        return parts.dropLast(1).joinToString(" ") to parts.last()
    }

    private fun field(c: ReadyContact, f: String): String = when (f) {
        "name" -> c.name; "role" -> c.role; "relation" -> c.relation; "phone" -> c.phone; "alt_phone" -> c.altPhone
        "email" -> c.email; "address" -> c.address; "radio" -> c.radio; "is_ice" -> if (c.isIce) "yes" else "no"; "notes" -> c.notes
        else -> ""
    }

    private fun vEsc(v: String) = v.replace("\\", "\\\\").replace(Regex("\\r?\\n"), "\\\\n").replace(";", "\\;").replace(",", "\\,")

    /** Folds a content line at 75 octets, never inside a multi-byte character. */
    private fun fold(line: String): String {
        if (line.toByteArray(Charsets.UTF_8).size <= 75) return line
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val ch = String(Character.toChars(cp))
            val b = ch.toByteArray(Charsets.UTF_8).size
            if (bytes + b > 75) { out.add(cur.toString()); cur.clear(); cur.append(' '); bytes = 1 }
            cur.append(ch); bytes += b
            i += Character.charCount(cp)
        }
        out.add(cur.toString())
        return out.joinToString("\r\n")
    }

    fun toVcard(contacts: List<ReadyContact>): String {
        val lines = mutableListOf<String>()
        for (c in contacts) {
            val (given, family) = splitName(c.name)
            val note = listOfNotNull(
                c.relation.takeIf { it.isNotBlank() }?.let { "Relation: $it" },
                c.radio.takeIf { it.isNotBlank() }?.let { "Radio: $it" },
                "Emergency (ICE) contact".takeIf { c.isIce },
                c.notes.takeIf { it.isNotBlank() }
            ).joinToString("\n")
            val cats = listOfNotNull(roleLabel(c.role), "ICE".takeIf { c.isIce }).joinToString(",") { vEsc(it) }
            fun add(l: String) = lines.add(fold(l))
            add("BEGIN:VCARD"); add("VERSION:3.0"); add("PRODID:-//Ready//Contacts//EN")
            add("FN:${vEsc(c.name)}")
            add("N:${vEsc(family)};${vEsc(given)};;;")
            if (c.relation.isNotBlank()) add("TITLE:${vEsc(c.relation)}")
            if (c.phone.isNotBlank()) add("TEL;TYPE=VOICE,PREF:${vEsc(c.phone)}")
            if (c.altPhone.isNotBlank()) add("TEL;TYPE=VOICE:${vEsc(c.altPhone)}")
            if (c.email.isNotBlank()) add("EMAIL;TYPE=INTERNET:${vEsc(c.email)}")
            if (c.address.isNotBlank()) add("ADR;TYPE=HOME:;;${vEsc(c.address)};;;;")
            if (c.radio.isNotBlank()) add("X-RADIO:${vEsc(c.radio)}")
            if (cats.isNotEmpty()) add("CATEGORIES:$cats")
            if (note.isNotEmpty()) add("NOTE:${vEsc(note)}")
            add("END:VCARD")
        }
        return if (lines.isEmpty()) "" else lines.joinToString("\r\n") + "\r\n"
    }

    fun toCsv(contacts: List<ReadyContact>): String {
        val rows = contacts.map { c -> ReadyChirp.csvLine(CSV_FIELDS.map { field(c, it) }, guardFormulas = true) }
        return BOM + (listOf(ReadyChirp.csvLine(CSV_FIELDS)) + rows).joinToString("\r\n") + "\r\n"
    }

    fun toGoogleCsv(contacts: List<ReadyContact>): String {
        val cols = listOf(
            "Name", "Given Name", "Family Name", "Title", "Notes", "Labels", "E-mail 1 - Type", "E-mail 1 - Value", "Phone 1 - Type", "Phone 1 - Value",
            "Phone 2 - Type", "Phone 2 - Value", "Address 1 - Type", "Address 1 - Formatted"
        )
        val rows = contacts.map { c ->
            val (given, family) = splitName(c.name)
            val notes = listOfNotNull(
                c.radio.takeIf { it.isNotBlank() }?.let { "Radio: $it" },
                "Emergency (ICE) contact".takeIf { c.isIce },
                c.notes.takeIf { it.isNotBlank() }
            ).joinToString("\n")
            val labels = listOfNotNull("Ready", roleLabel(c.role), "ICE".takeIf { c.isIce }).joinToString(" ::: ")
            ReadyChirp.csvLine(
                listOf(
                    c.name, given, family, c.relation, notes, labels,
                    if (c.email.isNotBlank()) "Home" else "", c.email, if (c.phone.isNotBlank()) "Mobile" else "", c.phone,
                    if (c.altPhone.isNotBlank()) "Other" else "", c.altPhone, if (c.address.isNotBlank()) "Home" else "", c.address
                ),
                guardFormulas = true
            )
        }
        return BOM + (listOf(ReadyChirp.csvLine(cols)) + rows).joinToString("\r\n") + "\r\n"
    }

    private fun details(c: ReadyContact) = listOf(
        "Phone" to c.phone, "Alt. phone" to c.altPhone, "Email" to c.email, "Radio" to c.radio, "Address" to c.address, "Notes" to c.notes
    ).filter { it.second.isNotBlank() }

    fun toText(contacts: List<ReadyContact>, title: String = "Emergency contacts"): String {
        val sorted = contacts.sortedByDescending { it.isIce }
        val out = mutableListOf(title, "=".repeat(title.length), "")
        for (c in sorted) {
            out.add(c.name + if (c.isIce) "  [ICE]" else "")
            out.add("  ${roleLabel(c.role)}${if (c.relation.isNotBlank()) " - ${c.relation}" else ""}")
            details(c).forEach { (k, v) -> out.add("  $k: ${v.replace(Regex("\\r?\\n"), "\n    ")}") }
            out.add("")
        }
        if (sorted.isEmpty()) { out.add("(no contacts)"); out.add("") }
        return out.joinToString("\n")
    }

    private fun mdCell(v: String) = v.replace("|", "\\|").replace(Regex("\\r?\\n"), "<br>")

    fun toMarkdown(contacts: List<ReadyContact>, title: String = "Emergency contacts"): String {
        val sorted = contacts.sortedByDescending { it.isIce }
        val out = mutableListOf(
            "# $title", "", "| Name | Role | Phone | Alt. phone | Email | Radio | Address | Notes |", "|---|---|---|---|---|---|---|---|"
        )
        for (c in sorted) {
            val role = roleLabel(c.role) + if (c.relation.isNotBlank()) " (${c.relation})" else ""
            out.add("| ${mdCell(c.name)}${if (c.isIce) " ★" else ""} | ${mdCell(role)} | ${mdCell(c.phone)} | ${mdCell(c.altPhone)} | ${mdCell(c.email)} | ${mdCell(c.radio)} | ${mdCell(c.address)} | ${mdCell(c.notes)} |")
        }
        if (sorted.any { it.isIce }) { out.add(""); out.add("★ = in-case-of-emergency (ICE) contact") }
        return out.joinToString("\n") + "\n"
    }

    fun toJson(contacts: List<ReadyContact>): String {
        val arr = JSONArray()
        contacts.forEach { c ->
            arr.put(JSONObject().apply {
                CSV_FIELDS.forEach { f ->
                    if (f == "is_ice") put(f, c.isIce) else put(f, field(c, f).ifBlank { null } ?: JSONObject.NULL)
                }
            })
        }
        return arr.toString(2) + "\n"
    }

    fun build(format: Format, contacts: List<ReadyContact>): String = when (format.key) {
        "vcf" -> toVcard(contacts)
        "csv" -> toCsv(contacts)
        "google" -> toGoogleCsv(contacts)
        "txt" -> toText(contacts)
        "md" -> toMarkdown(contacts)
        else -> toJson(contacts)
    }

    fun fileName(format: Format, today: String) = "ready-contacts${format.suffix}-$today.${format.ext}"
}
