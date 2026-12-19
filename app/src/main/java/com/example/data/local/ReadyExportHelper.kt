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
    val waypoints: List<ReadyWaypoint>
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
    fun buildChirpCsv(channels: List<ReadyRadioChannel>): String {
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
                        "Med: ${med.name} ${med.dose} — ${med.qty.toInt()} ${med.unit}" +
                            listOfNotNull(days, med.expiryDate?.let { "Exp $it" }).joinToString(", ").let { if (it.isNotBlank()) " ($it)" else "" }
                    )
                }
            }
        }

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
                sc.steps.take(12).forEach { st ->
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
                    detail = "Fuel: ${v.fuelPct}% ${v.fuelType} (~${v.estimatedRangeKm.toInt()} km)  •  Kit: ${if (v.hasKit) "Yes" else "No"}" +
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

        writer.finish()
        return pdf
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
