package com.example.data.local

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyDocument
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRadioChannel
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ReadyVehicle
import com.example.data.model.ReadyWaypoint
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale

data class EmergencyBinderPayload(
    val household: HouseholdSettings,
    val contacts: List<ReadyContact>,
    val meetingPoints: List<ReadyMeetingPoint>,
    val radioChannels: List<ReadyRadioChannel>,
    val members: List<ReadyMember>,
    val medications: List<ReadyMedication>,
    val scenarios: List<ReadyScenarioWithSteps>,
    val documents: List<ReadyDocument>,
    val cashStashes: List<ReadyCashStash>,
    val powerStations: List<ReadyPowerStation>,
    val generators: List<ReadyGenerator>,
    val vehicles: List<ReadyVehicle>,
    val waypoints: List<ReadyWaypoint>,
    val plan: com.example.data.model.ReadyPlanSettings = com.example.data.model.ReadyPlanSettings(),
    val crisisLog: List<com.example.data.model.ReadyCrisisLogEntry> = emptyList(),
    val includeWalletCards: Boolean = true,
    val includeCrisisLog: Boolean = true
)

object ReadyExportHelper {

    private const val PAGE_WIDTH = 595 // A4 points (72 dpi)
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 40f
    private const val MARGIN_TOP = 44f
    private const val MARGIN_BOTTOM = 44f
    private const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN_X * 2f

    /**
     * Builds a standards-compliant CHIRP CSV string for programming handheld/mobile radios.
     * Escapes formula-triggering leading characters (=, +, -, @, tab, CR) to prevent CSV injection.
     */
    fun buildChirpCsv(channels: List<ReadyRadioChannel>): String = ReadyChirp.export(channels)

    @Suppress("unused")
    private fun buildChirpCsvLegacy(channels: List<ReadyRadioChannel>): String {
        val header = listOf(
            "Location", "Name", "Frequency", "Duplex", "Offset",
            "Tone", "rToneFreq", "cToneFreq", "DtcsCode", "DtcsPolarity",
            "RxDtcsCode", "CrossMode", "Mode", "TStep", "Skip",
            "Power", "Comment", "URCALL", "RPT1CALL", "RPT2CALL", "DVCODE"
        ).joinToString(",")

        val sb = StringBuilder()
        sb.appendLine(header)
        channels.forEachIndexed { idx, ch ->
            val freq = String.format(Locale.US, "%.6f", ch.mhz.coerceAtLeast(0.0))
            val duplex = when (ch.duplex.trim().lowercase()) {
                "+", "plus" -> "+"
                "-", "minus" -> "-"
                "off" -> "off"
                else -> ""
            }
            val toneMode = when (ch.toneMode.trim().lowercase()) {
                "tone", "tx", "ctcss" -> "Tone"
                "tsql", "rx/tx" -> "TSQL"
                "dtcs", "dcs" -> "DTCS"
                else -> ""
            }
            val toneFreq = ch.tone?.let { String.format(Locale.US, "%.1f", it) } ?: "88.5"
            val comment = listOf(ch.service, ch.purpose, ch.notes)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" | ")
            val row = listOf(
                (idx + 1).toString(),
                ch.name.take(16),
                freq,
                duplex,
                if (duplex == "+" || duplex == "-") "0.600000" else "0.000000",
                toneMode,
                toneFreq,
                toneFreq,
                "023",
                "NN",
                "023",
                "Tone->Tone",
                ch.mode.ifBlank { "FM" },
                "5.00",
                "",
                "5.0W",
                comment,
                "", "", "", ""
            ).joinToString(",") { csvCell(it) }
            sb.appendLine(row)
        }
        return sb.toString()
    }

    private fun csvCell(raw: String): String {
        val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        val safe = if (cleaned.isNotEmpty() && cleaned[0] in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$cleaned"
        } else {
            cleaned
        }
        return if (safe.contains(',') || safe.contains('"') || safe.contains('\n')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    /**
     * Renders a multi-page printable offline Emergency Binder PDF directly to [outputStream].
     */
    fun writeEmergencyBinderPdf(payload: EmergencyBinderPayload, outputStream: OutputStream) {
        val doc = buildEmergencyBinderPdfDocument(payload)
        try {
            doc.writeTo(outputStream)
        } finally {
            doc.close()
        }
    }

    /**
     * Opens Android's system Print / Save-as-PDF sheet using [PrintManager] (zero storage permissions).
     */
    fun printEmergencyBinder(context: Context, payload: EmergencyBinderPayload) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val jobName = "Ready_Emergency_Binder_${ReadyDateUtil.todayIso()}"
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder("$jobName.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onWriteCancelled()
                    return
                }
                val pdfDoc = buildEmergencyBinderPdfDocument(payload)
                try {
                    FileOutputStream(destination.fileDescriptor).use { out ->
                        pdfDoc.writeTo(out)
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                } finally {
                    pdfDoc.close()
                }
            }
        }
        printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    }

    private fun buildEmergencyBinderPdfDocument(payload: EmergencyBinderPayload): PdfDocument {
        val pdf = PdfDocument()
        val writer = PdfBinderWriter(pdf)

        // Cover Header
        writer.drawTitleBanner(
            title = "READY — ${payload.household.householdName.uppercase()} EMERGENCY BINDER",
            subtitle = "Generated offline on ${ReadyDateUtil.todayIso()}  •  " +
                "${payload.members.size} household member(s)  •  " +
                "Target: ${payload.household.targetDays} days" +
                if (payload.household.location.isNotBlank()) "  •  ${payload.household.location}" else ""
        )

        // 1. Emergency Contacts (ICE first)
        writer.drawSectionHeader("1. Emergency & Family Contacts (${payload.contacts.size})")
        if (payload.contacts.isEmpty()) {
            writer.drawMutedLine("No contacts recorded yet.")
        } else {
            payload.contacts.sortedByDescending { it.isIce }.forEach { c ->
                val iceTag = if (c.isIce) "[ICE] " else ""
                val role = c.relation.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                writer.drawItem(
                    headline = "$iceTag${c.name}$role",
                    detail = listOfNotNull(
                        c.phone.takeIf { it.isNotBlank() }?.let { "Phone: $it" },
                        c.address.takeIf { it.isNotBlank() }?.let { "Addr: $it" },
                        c.notes.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                )
            }
        }

        // 2. Rally & Meeting Points
        writer.drawSectionHeader("2. Rally & Meeting Points (${payload.meetingPoints.size})")
        if (payload.meetingPoints.isEmpty()) {
            writer.drawMutedLine("No meeting points configured.")
        } else {
            payload.meetingPoints.forEach { mp ->
                val dist = mp.distanceKm?.let { String.format(Locale.US, "%.1f km", it) }
                writer.drawItem(
                    headline = "${mp.name} [${mp.kind}]",
                    detail = listOfNotNull(
                        mp.address.takeIf { it.isNotBlank() },
                        dist,
                        mp.route.takeIf { it.isNotBlank() }?.let { "Route: $it" },
                        mp.notes.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                )
            }
        }

        // 3. Radio & Communications Plan
        writer.drawSectionHeader("3. Radio & Comms Plan (${payload.radioChannels.size})")
        if (payload.radioChannels.isEmpty()) {
            writer.drawMutedLine("No radio frequencies recorded.")
        } else {
            payload.radioChannels.forEachIndexed { idx, ch ->
                val tone = ch.tone?.let { "Tone ${ch.toneMode.ifBlank { "CTCSS" }} ${String.format(Locale.US, "%.1f", it)} Hz" }
                writer.drawItem(
                    headline = "CH ${idx + 1}: ${ch.name} — ${String.format(Locale.US, "%.4f", ch.mhz)} MHz (${ch.mode})",
                    detail = listOfNotNull(
                        ch.service.takeIf { it.isNotBlank() },
                        ch.duplex.takeIf { it.isNotBlank() }?.let { "Duplex $it" },
                        tone,
                        ch.purpose.takeIf { it.isNotBlank() },
                        ch.notes.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                )
            }
        }

        // 4. Household Members & Medications
        writer.drawSectionHeader("4. Household Medical Profile (${payload.members.size} members, ${payload.medications.size} meds)")
        if (payload.members.isEmpty()) {
            writer.drawMutedLine("No household member profiles added.")
        } else {
            val medsByMember = payload.medications.groupBy { it.memberId }
            payload.members.forEach { m ->
                writer.drawItem(
                    headline = "${m.name} (${m.kind})${if (m.bloodType.isNotBlank()) " — Blood: ${m.bloodType}" else ""}",
                    detail = listOfNotNull(
                        m.allergies.takeIf { it.isNotBlank() }?.let { "Allergies: $it" },
                        m.medical.takeIf { it.isNotBlank() }?.let { "Conditions: $it" },
                        m.notes.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                )
                medsByMember[m.id].orEmpty().forEach { med ->
                    val days = med.daysSupplyLeft()?.let { "~$it days left" }
                    writer.drawBullet(
                        "Med: ${med.name} ${med.dose} — ${com.example.ui.components.numberText(med.estimatedLeftToday())} ${med.unit}" +
                            listOfNotNull(days, med.expiryDate?.let { "Exp $it" }).joinToString(", ").let { if (it.isNotBlank()) " ($it)" else "" }
                    )
                }
            }
        }

        // Stay or go: what was decided in advance, with room to write what was not.
        writer.drawSectionHeader("Stay-or-go plan")
        payload.plan.go.rows(payload.meetingPoints).forEach { (label, value) -> writer.drawItem(label, value.ifBlank { "______________________________" }) }

        // 5. Emergency Plans & Action Steps
        writer.drawSectionHeader("5. Emergency Scenarios & Action Plans (${payload.scenarios.size})")
        if (payload.scenarios.isEmpty()) {
            writer.drawMutedLine("No emergency scenarios added.")
        } else {
            payload.scenarios.sortedByDescending { it.scenario.active }.forEach { sc ->
                val activeTag = if (sc.scenario.active) "[ACTIVE] " else ""
                writer.drawItem(
                    headline = "$activeTag${sc.scenario.name} (${sc.scenario.category.uppercase()} · ${sc.scenario.durationDays}d)",
                    detail = sc.scenario.description
                )
                sc.steps.forEach { st ->
                    val mark = if (st.done) "[x]" else "[ ]"
                    writer.drawBullet("$mark [${st.phaseLabel.uppercase()}] ${st.text}")
                }
            }
        }

        // 6. Vehicles, Evacuation Waypoints & Backup Power
        if (payload.vehicles.isNotEmpty() || payload.waypoints.isNotEmpty()) {
            writer.drawSectionHeader("6. Vehicles & Evacuation Waypoints")
            payload.vehicles.forEach { v ->
                writer.drawItem(
                    headline = "${v.name}${if (v.makeModel.isNotBlank()) " (${v.makeModel})" else ""}",
                    detail = "Fuel: ${v.fuelPct}% ${v.fuelType}${v.estimatedRangeKm?.let { " (~${it.toInt()} km)" } ?: ""}  •  Kit: ${if (v.hasKit) "Yes" else "No"}" +
                        (v.lastService?.let { "  •  Last service: $it" } ?: "")
                )
            }
            payload.waypoints.forEach { wp ->
                val coords = if (wp.lat != null && wp.lng != null) {
                    String.format(Locale.US, "%.5f, %.5f", wp.lat, wp.lng)
                } else null
                writer.drawItem(
                    headline = "Waypoint: ${wp.name} [${wp.kind}]",
                    detail = listOfNotNull(
                        wp.address.takeIf { it.isNotBlank() },
                        coords,
                        wp.distanceKm?.let { String.format(Locale.US, "%.1f km", it) },
                        wp.route.takeIf { it.isNotBlank() }?.let { "Route: $it" }
                    ).joinToString("  •  ")
                )
            }
        }

        // 7. Critical Documents, Cash & Backup Power
        writer.drawSectionHeader("7. Critical Documents, Cash & Backup Power")
        payload.documents.forEach { d ->
            val flags = buildList {
                if (d.printed) add("Printed")
                if (d.inGoBag) add("Go-Bag")
                if (d.digitalBackup) add("Digital")
                if (d.inSafe) add("Safe")
            }.joinToString(", ").ifBlank { "No backup flags" }
            writer.drawItem(
                headline = "${d.name} [${d.category}]",
                detail = listOfNotNull(flags, d.location.takeIf { it.isNotBlank() }?.let { "Loc: $it" }).joinToString("  •  ")
            )
        }
        payload.cashStashes.forEach { c ->
            writer.drawItem(
                headline = "Cash: ${c.location} — ${String.format(Locale.US, "%.0f", c.amount)} ${c.currency}",
                detail = listOfNotNull(c.denominations.takeIf { it.isNotBlank() }, c.notes.takeIf { it.isNotBlank() }).joinToString("  •  ")
            )
        }
        payload.powerStations.forEach { ps ->
            writer.drawItem(
                headline = "Power Station: ${ps.name} (${ps.capacityWh.toInt()} Wh)",
                detail = "Charge: ${ps.chargePct}%  •  Max output: ${ps.maxWatts.toInt()}W" +
                    (ps.location.takeIf { it.isNotBlank() }?.let { "  •  $it" } ?: "")
            )
        }
        payload.generators.forEach { g ->
            writer.drawItem(
                headline = "Generator: ${g.name} (${g.runningWatts.toInt()}W / ${g.startingWatts.toInt()}W peak)",
                detail = listOfNotNull(
                    "Fuel: ${g.fuelType}",
                    g.tankLiters.takeIf { it > 0 }?.let { "Tank ${String.format(Locale.US, "%.1f", it)}L" },
                    g.lastRun?.let { "Last run $it" },
                    g.location.takeIf { it.isNotBlank() }
                ).joinToString("  •  ")
            )
        }

        if (payload.includeWalletCards) drawWalletCards(writer, payload)
        if (payload.includeCrisisLog) drawCrisisLogSheet(writer, payload)

        writer.finish()
        return pdf
    }

    private val PET_KINDS = setOf("dog", "cat", "other_pet")
    private const val CARD_CONTACTS_MAX = 5

    /** Contacts for a member's card: household list first, then the member's own; else ICE first then A–Z. */
    internal fun cardContacts(member: ReadyMember, contacts: List<ReadyContact>, plan: com.example.data.model.ReadyPlanSettings): List<ReadyContact> {
        val byId = contacts.associateBy { it.id }
        val ids = (plan.cardContactsAll + member.cardContacts).distinct().filter { it in byId }
        if (ids.isNotEmpty()) return ids.take(CARD_CONTACTS_MAX).mapNotNull { byId[it] }
        return (contacts.filter { it.isIce }.sortedBy { it.name.lowercase() } + contacts.filter { !it.isIce }.sortedBy { it.name.lowercase() })
            .take(CARD_CONTACTS_MAX)
    }

    /** The family's primary radio channel (chosen, else one named family/check-in, else the first non-NOAA) and backup. */
    internal fun familyChannels(channels: List<ReadyRadioChannel>, plan: com.example.data.model.ReadyPlanSettings): Pair<ReadyRadioChannel?, ReadyRadioChannel?> {
        val chosen = plan.radioPrimaryChannel?.let { id -> channels.firstOrNull { it.id == id } }
        val primary = chosen
            ?: channels.firstOrNull { Regex("family|check", RegexOption.IGNORE_CASE).containsMatchIn("${it.purpose} ${it.name}") }
            ?: channels.firstOrNull { it.service != "NOAA" }
        val backup = plan.radioBackupChannel?.let { id -> channels.firstOrNull { it.id == id } }?.takeIf { it != primary }
        return primary to backup
    }

    internal fun channelLine(c: ReadyRadioChannel): String =
        String.format(Locale.US, "%.4f MHz", c.mhz) + when {
            c.toneMode == "DTCS" && c.dtcs != null -> " DCS ${c.dtcs}"
            c.tone != null -> " tone ${c.tone}"
            else -> ""
        }

    private fun drawWalletCards(writer: PdfBinderWriter, payload: EmergencyBinderPayload) {
        val people = payload.members.filter { it.kind !in PET_KINDS }
        if (people.isEmpty()) return
        writer.newPage()
        writer.drawSectionHeader("Wallet cards")
        writer.drawMutedLine("Cut along the dashed line, fold in the middle, laminate or keep in a wallet. Credit-card size.")
        val plan = payload.plan
        val (primary, backup) = familyChannels(payload.radioChannels, plan)
        val times = plan.checkins.take(2).joinToString(", ") { c ->
            if (c.every == "day") String.format(Locale.US, "daily %02d:%02d", c.hour, c.minute) else String.format(Locale.US, "every hour at :%02d", c.minute)
        }
        val medsByMember = payload.medications.groupBy { it.memberId }
        people.forEach { m ->
            val front = mutableListOf<Pair<String, Int>>() // 0 normal, 1 bold, 2 title, 3 name, 4 subheading
            front += "EMERGENCY CARD · ${payload.household.householdName}" to 2
            front += m.name to 3
            m.birthDate?.takeIf { it.isNotBlank() }?.let { front += "Born $it" to 0 }
            val med = listOfNotNull(
                m.bloodType.takeIf { it.isNotBlank() }?.let { "Blood $it" },
                m.allergies.takeIf { it.isNotBlank() }?.let { "Allergies: $it" },
                m.medical.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            if (med.isNotBlank()) front += "Medical: $med" to 0
            val medList = medsByMember[m.id].orEmpty().joinToString(", ") { "${it.name}${if (it.dose.isNotBlank()) " ${it.dose}" else ""}" }
            if (medList.isNotBlank()) front += "Takes: $medList" to 0
            front += "If found or hurt, call:" to 4
            val ice = cardContacts(m, payload.contacts, plan)
            if (ice.isEmpty()) front += "__________________ : __________" to 0
            ice.forEach { c ->
                front += "${if (c.isIce) "★ " else ""}${c.name}${if (c.relation.isNotBlank()) " (${c.relation})" else ""}: ${c.phone.ifBlank { c.altPhone.ifBlank { "__________" } }}" to 1
            }
            front += "Emergency: ${plan.emergencyNumber.ifBlank { "__________" }}" to 1

            val back = mutableListOf<Pair<String, Int>>()
            back += "IF WE GET SEPARATED" to 2
            payload.meetingPoints.take(3).forEachIndexed { i, p ->
                back += "${i + 1}. ${p.name}${if (p.address.isNotBlank()) ", ${p.address}" else ""}" to 1
            }
            if (payload.meetingPoints.isEmpty()) back += "Meet at: __________________" to 0
            back += "Radio" to 4
            back += ((primary?.let { "${it.name} ${channelLine(it)}" } ?: "Channel: ______") + if (times.isNotBlank()) " · $times" else "") to 0
            backup?.let { back += "Backup: ${it.name} ${channelLine(it)}" to 0 }
            back += "Plan" to 4
            back += listOf(plan.pacePrimary, plan.paceAlternate, plan.paceContingency).filter { it.isNotBlank() }.joinToString(" → ") to 0
            back += "Text, don't call: texts get through when lines are busy." to 5
            writer.drawWalletCard(front, back)
        }
    }

    private fun drawCrisisLogSheet(writer: PdfBinderWriter, payload: EmergencyBinderPayload) {
        writer.newPage()
        writer.drawSectionHeader("Crisis log")
        writer.drawMutedLine("Write down times, decisions, who checked in and where, radio messages, damage and supplies used.")
        val rows = payload.crisisLog.sortedBy { it.at }.map { r ->
            listOf(
                ReadyDateUtil.localDateTime(r.at),
                r.who,
                r.text + (r.amount?.let { " (${String.format(Locale.US, "%.2f", it)} ${payload.household.currency})" } ?: "") + (r.reference.takeIf { it.isNotBlank() }?.let { " #$it" } ?: ""),
                listOf(r.place, r.channel).filter { it.isNotBlank() }.joinToString(" · ")
            )
        }
        writer.drawTable(
            headers = listOf("Time", "Who", "What happened", "Where / channel"),
            widths = listOf(80f, 80f, CONTENT_WIDTH - 80f - 80f - 110f, 110f),
            rows = rows,
            blankRows = maxOf(12, 24 - rows.size)
        )
    }

    private class PdfBinderWriter(private val pdf: PdfDocument) {
        private var pageNumber = 0
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = MARGIN_TOP

        private val bannerBgPaint = Paint().apply { color = Color.rgb(24, 34, 42) }
        private val bannerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val bannerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            textSize = 9.5f
        }
        private val sectionBgPaint = Paint().apply { color = Color.rgb(241, 245, 249) }
        private val sectionAccentPaint = Paint().apply { color = Color.rgb(217, 119, 6) }
        private val sectionTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val headlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(51, 65, 85)
            textSize = 9f
        }
        private val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            textSize = 9f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        private val dividerPaint = Paint().apply {
            color = Color.rgb(226, 232, 240)
            strokeWidth = 0.7f
        }
        private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(148, 163, 184)
            textSize = 8f
        }

        init {
            startNewPage()
        }

        private fun startNewPage() {
            page?.let { current ->
                drawFooter()
                pdf.finishPage(current)
            }
            pageNumber += 1
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val newPage = pdf.startPage(info)
            page = newPage
            canvas = newPage.canvas
            y = MARGIN_TOP
        }

        private fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > PAGE_HEIGHT - MARGIN_BOTTOM) {
                startNewPage()
            }
        }

        private fun drawFooter() {
            val c = canvas ?: return
            c.drawLine(MARGIN_X, PAGE_HEIGHT - 30f, PAGE_WIDTH - MARGIN_X, PAGE_HEIGHT - 30f, dividerPaint)
            c.drawText("Ready Offline Emergency Binder  •  Keep printed copy in Go-Bag", MARGIN_X, PAGE_HEIGHT - 18f, footerPaint)
            val pageStr = "Page $pageNumber"
            val w = footerPaint.measureText(pageStr)
            c.drawText(pageStr, PAGE_WIDTH - MARGIN_X - w, PAGE_HEIGHT - 18f, footerPaint)
        }

        fun drawTitleBanner(title: String, subtitle: String) {
            ensureSpace(58f)
            val c = canvas ?: return
            c.drawRoundRect(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + 48f, 6f, 6f, bannerBgPaint)
            c.drawText(title, MARGIN_X + 14f, y + 22f, bannerTitlePaint)
            c.drawText(subtitle, MARGIN_X + 14f, y + 38f, bannerSubPaint)
            y += 60f
        }

        fun drawSectionHeader(title: String) {
            ensureSpace(34f)
            val c = canvas ?: return
            y += 6f
            c.drawRect(MARGIN_X, y, PAGE_WIDTH - MARGIN_X, y + 20f, sectionBgPaint)
            c.drawRect(MARGIN_X, y, MARGIN_X + 4f, y + 20f, sectionAccentPaint)
            c.drawText(title, MARGIN_X + 12f, y + 14f, sectionTextPaint)
            y += 28f
        }

        fun drawMutedLine(text: String) {
            ensureSpace(16f)
            canvas?.drawText(text, MARGIN_X + 6f, y + 10f, mutedPaint)
            y += 16f
        }

        fun drawItem(headline: String, detail: String) {
            val headLines = wrapText(headline, headlinePaint, CONTENT_WIDTH - 12f)
            val detailLines = if (detail.isNotBlank()) wrapText(detail, bodyPaint, CONTENT_WIDTH - 12f) else emptyList()
            val totalH = headLines.size * 13f + detailLines.size * 12f + 8f
            ensureSpace(totalH)
            val c = canvas ?: return
            headLines.forEach { line ->
                c.drawText(line, MARGIN_X + 6f, y + 10f, headlinePaint)
                y += 13f
            }
            detailLines.forEach { line ->
                c.drawText(line, MARGIN_X + 6f, y + 9f, bodyPaint)
                y += 12f
            }
            c.drawLine(MARGIN_X + 6f, y + 3f, PAGE_WIDTH - MARGIN_X, y + 3f, dividerPaint)
            y += 8f
        }

        fun drawBullet(text: String) {
            val lines = wrapText("• $text", bodyPaint, CONTENT_WIDTH - 24f)
            ensureSpace(lines.size * 12f + 3f)
            val c = canvas ?: return
            lines.forEach { line ->
                c.drawText(line, MARGIN_X + 16f, y + 9f, bodyPaint)
                y += 12f
            }
            y += 2f
        }

        private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
            val words = text.replace("\n", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            val lines = mutableListOf<String>()
            var current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current = StringBuilder(candidate)
                } else {
                    if (current.isNotEmpty()) lines.add(current.toString())
                    current = StringBuilder(word)
                }
            }
            if (current.isNotEmpty()) lines.add(current.toString())
            return lines
        }

        fun newPage() {
            if (y > MARGIN_TOP + 1f) startNewPage()
        }

        private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f, 3f), 0f)
        }
        private val foldPaint = Paint().apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 0.6f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(2f, 2f), 0f)
        }
        private fun cardPaint(style: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (style) { 2 -> Color.rgb(185, 28, 28); 4 -> Color.rgb(100, 116, 139); 5 -> Color.rgb(100, 116, 139); else -> Color.rgb(15, 23, 42) }
            textSize = when (style) { 3 -> 10f; 2 -> 6.4f; else -> 6.4f }
            typeface = when (style) {
                1, 2, 3 -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                5 -> Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
                4 -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                else -> Typeface.SANS_SERIF
            }
        }

        /** One credit-card (85.6 × 54 mm) card: front and back side by side, to cut out and fold. */
        fun drawWalletCard(front: List<Pair<String, Int>>, back: List<Pair<String, Int>>) {
            val w = 85.6f / 25.4f * 72f
            val h = 54f / 25.4f * 72f
            ensureSpace(h + 14f)
            val c = canvas ?: return
            val x0 = MARGIN_X
            c.drawRect(x0, y, x0 + 2 * w, y + h, cardBorderPaint)
            c.drawLine(x0 + w, y, x0 + w, y + h, foldPaint)
            listOf(front to x0, back to x0 + w).forEach { (lines, fx) ->
                var ty = y + 11f
                val maxW = w - 12f
                for ((text, style) in lines) {
                    val paint = cardPaint(style)
                    val wrapped = wrapText(text, paint, maxW)
                    for (line in wrapped) {
                        if (ty > y + h - 4f) break
                        c.drawText(line, fx + 6f, ty, paint)
                        ty += paint.textSize + 1.8f
                    }
                    if (style == 3) ty += 1f
                }
            }
            y += h + 14f
        }

        private val tableHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 9f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val gridPaint = Paint().apply {
            color = Color.rgb(148, 163, 184)
            style = Paint.Style.STROKE
            strokeWidth = 0.6f
        }

        fun drawTable(headers: List<String>, widths: List<Float>, rows: List<List<String>>, blankRows: Int) {
            fun header() {
                ensureSpace(18f)
                val c = canvas ?: return
                var x = MARGIN_X
                headers.forEachIndexed { i, t ->
                    c.drawRect(x, y, x + widths[i], y + 16f, gridPaint)
                    c.drawText(t, x + 4f, y + 11.5f, tableHeadPaint)
                    x += widths[i]
                }
                y += 16f
            }
            header()
            val all = rows + List(blankRows) { List(headers.size) { "" } }
            for (r in all) {
                val wrapped = r.mapIndexed { i, t -> wrapText(t, bodyPaint, widths[i] - 8f) }
                val rowH = maxOf(20f, (wrapped.maxOfOrNull { it.size } ?: 1) * 11f + 8f)
                if (y + rowH > PAGE_HEIGHT - MARGIN_BOTTOM) { startNewPage(); header() }
                val c = canvas ?: return
                var x = MARGIN_X
                wrapped.forEachIndexed { i, lines ->
                    c.drawRect(x, y, x + widths[i], y + rowH, gridPaint)
                    lines.forEachIndexed { li, line -> c.drawText(line, x + 4f, y + 12f + li * 11f, bodyPaint) }
                    x += widths[i]
                }
                y += rowH
            }
            y += 8f
        }

        fun finish() {
            page?.let { current ->
                drawFooter()
                pdf.finishPage(current)
            }
            page = null
            canvas = null
        }
    }
}
