package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DocumentText
import com.example.data.local.PdfText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CancellationException

/** Text of PDFs, saved emails and web pages, read on the phone for the search. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun pdf(name: String) = File(javaClass.getResource("/pdf/$name")!!.toURI())

    @Test
    fun readsEachPage() {
        for (name in listOf("manual.pdf", "protected.pdf")) { // protected: opens without a password, as many manuals do
            val r = PdfText.read(context, pdf(name))
            assertEquals(name, PdfText.Status.READY, r.status)
            assertEquals("an empty page keeps its number", 3, r.pages.size)
            assertEquals("EU2200i generator\n\nRead this manual before use.", r.pages[0])
            assertEquals("", r.pages[1])
            assertTrue(r.pages[2], r.pages[2].replace("\n\n", "\n").startsWith("Oil change interval\nChange the engine oil after the first 20 hours,\nthen every 100 hours. Use SAE 10W-30."))
            assertTrue(r.pages[2], "Vérifiez le niveau d’huile à froid. Größe" in r.pages[2])
        }
        assertTrue("no temporary files are left", File(context.cacheDir, "pdf_text").list().orEmpty().isEmpty())
    }

    @Test
    fun saysWhyThereIsNoText() {
        assertEquals(PdfText.Status.NO_TEXT, PdfText.read(context, pdf("scan.pdf")).status)
        assertEquals(PdfText.Status.LOCKED, PdfText.read(context, pdf("password.pdf")).status)
        val broken = File(context.cacheDir, "broken.pdf").apply { writeText("%PDF-1.4 nothing more") }
        assertEquals(PdfText.Status.FAILED, PdfText.read(context, broken).status)
        val cut = File(context.cacheDir, "cut.pdf").apply { writeBytes(pdf("manual.pdf").readBytes().let { it.copyOf(it.size / 2) }) }
        PdfText.read(context, cut) // whatever it finds, no error comes out
    }

    @Test(expected = CancellationException::class)
    fun canBeStopped() { PdfText.read(context, pdf("manual.pdf")) { throw CancellationException("stop") } }

    @Test
    fun readsEmailsAndPages() {
        val mail = "From: =?UTF-8?Q?Caf=C3=A9_Outils?= <shop@example.com>\r\nTo: me@example.com\r\nSubject: =?UTF-8?B?R2FyYW50aWUgw6l0ZW5kdWU=?=\r\nMIME-Version: 1.0\r\n" +
            "Content-Type: multipart/mixed; boundary=\"b1\"\r\n\r\n--b1\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n" +
            "<html><head><style>p{}</style></head><body><p>Votre garantie =\r\nest valide 3 ann=C3=A9es</p></body></html>\r\n--b1\r\nContent-Type: application/pdf\r\nContent-Disposition: attachment; filename=a.pdf\r\n" +
            "Content-Transfer-Encoding: base64\r\n\r\nAAAA\r\n--b1--\r\n"
        val want = "Subject: Garantie étendue\nFrom: Café Outils <shop@example.com>\nTo: me@example.com\n\nVotre garantie est valide 3 années"
        assertEquals(want, DocumentText.of(mail.toByteArray(Charsets.ISO_8859_1), "eml"))
        assertEquals("the Hub does not always say it is an email", want, DocumentText.of(mail.toByteArray(Charsets.ISO_8859_1), "txt"))
        assertEquals("Order 12\n\nTotal 5 €", DocumentText.of("<!doctype html><title>x</title><p>Order 12</p><p>Total 5&nbsp;&euro;</p>".toByteArray(), "txt"))
        assertEquals("Store: ACME\nTotal: 5", DocumentText.of("Store:   ACME\r\nTotal: 5\n".toByteArray(), "txt"))
        assertNull("a picture", DocumentText.of(byteArrayOf(1, 0, 2, 0), "bin"))
    }

    /** Real books, compared with what another reader finds: READY_PDFS is a folder of name.pdf with name.txt next to it. */
    @Test
    fun readsRealBooks() {
        val dir = System.getenv("READY_PDFS")?.let(::File)
        assumeTrue(dir != null)
        val word = Regex("[\\p{L}]{4,}")
        dir!!.listFiles()!!.filter { it.extension == "pdf" }.sorted().forEach { f ->
            val t = System.nanoTime()
            val r = PdfText.read(context, f)
            val ms = (System.nanoTime() - t) / 1_000_000
            val want = word.findAll(File(dir, f.nameWithoutExtension + ".txt").readText().lowercase()).map { it.value }.toSet()
            val got = r.pages.flatMap { p -> word.findAll(p.lowercase()).map { it.value }.toList() }.toSet()
            println("REF ${f.name} ${f.length() / 1000}kB ${r.status} pages=${r.pages.size} ${ms}ms words=${got.size}/${want.size} missing=${(want - got).size} ${(want - got).take(5)}")
        }
    }
}
