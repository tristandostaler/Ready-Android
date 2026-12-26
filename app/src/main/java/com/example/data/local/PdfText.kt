package com.example.data.local

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxConfig
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.Writer
import kotlin.coroutines.cancellation.CancellationException

/**
 * The text of a PDF, page by page, for the search. Android can draw a PDF but only its latest versions give its text, so
 * PdfBox reads it. The result follows the Hub's `server/manual-worker.mjs`.
 */
object PdfText {
    enum class Status { READY, NO_TEXT, LOCKED, FAILED }
    class Result(val status: Status, val pages: List<String> = emptyList())

    /** Longer than any real page; a document past [MAX_CHARS] is searchable up to there. */
    private const val MAX_PAGE_CHARS = 20_000
    private const val MAX_CHARS = 20_000_000

    /** [alive] is called before each page and throws to stop. Files come from anywhere: a bad one gives a [Status], not an error. */
    fun read(context: Context, file: File, alive: () -> Unit = {}): Result {
        PDFBoxResourceLoader.init(context.applicationContext)
        // It would read every font of the phone first, which takes long and only matters for drawing.
        PDFBoxConfig.setFontLoadLevel(PDFBoxConfig.FontLoadLevel.NONE)
        val temp = File(context.cacheDir, "pdf_text").apply { mkdirs() }
        return try {
            // A few megabytes in memory, the rest of a large file in temporary files.
            PDDocument.load(file, MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(temp)).use { doc ->
                val pages = Pages(alive)
                pages.writeText(doc, Nowhere)
                val all = List(doc.numberOfPages) { pages.found[it + 1].orEmpty() }
                if (all.all { it.isBlank() }) Result(if (pages.damaged) Status.FAILED else Status.NO_TEXT) else Result(Status.READY, all)
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Stopped) { throw e.why
        } catch (e: InvalidPasswordException) { Result(Status.LOCKED)
        } catch (e: Exception) { Result(Status.FAILED)
        } catch (e: OutOfMemoryError) { Result(Status.FAILED)
        } catch (e: StackOverflowError) { Result(Status.FAILED)
        } catch (e: LinkageError) { Result(Status.LOCKED) } // encrypted for a certificate: the library for that is left out
    }

    private class Stopped(val why: Throwable) : RuntimeException(why)

    private class Pages(private val alive: () -> Unit) : PDFTextStripper() {
        val found = HashMap<Int, String>()
        var damaged = false
        private val text = StringBuilder()
        private var chars = 0

        override fun processPage(page: PDPage) {
            try { alive() } catch (e: Throwable) { throw Stopped(e) }
            text.setLength(0)
            if (chars >= MAX_CHARS) return
            // One damaged page does not hide the others.
            try { super.processPage(page) } catch (e: Exception) { damaged = true } catch (e: StackOverflowError) { damaged = true }
            tidy(text).takeIf { it.isNotEmpty() }?.let { found[currentPageNo] = it; chars += it.length }
        }

        private fun put(s: String) { if (text.length < MAX_PAGE_CHARS * 2) text.append(s) }
        override fun writeString(s: String) = put(s)
        override fun writeWordSeparator() = put(" ")
        override fun writeLineSeparator() = put("\n")
        override fun writeParagraphSeparator() = put("\n")
        override fun writeParagraphStart() {}
        override fun writeParagraphEnd() {}
        override fun writePageStart() {}
        override fun writePageEnd() {}
    }

    private object Nowhere : Writer() {
        override fun write(b: CharArray, off: Int, len: Int) {}
        override fun flush() {}
        override fun close() {}
    }

    private val CONTROL = Regex("[\\u0000-\\u0008\\u000b-\\u001f\\u007f\\ufffd]+")
    private val SPACES = Regex("[ \\t\\u00a0]+")
    private val LINE_END = Regex(" ?\\n ?")
    private val EMPTY_LINES = Regex("\\n{3,}")

    private fun tidy(s: CharSequence) = s.replace(CONTROL, " ").replace(SPACES, " ").replace(LINE_END, "\n").replace(EMPTY_LINES, "\n\n").trim().take(MAX_PAGE_CHARS)
}
