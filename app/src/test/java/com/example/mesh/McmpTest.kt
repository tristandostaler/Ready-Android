package com.example.mesh

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The compression must stay readable by other apps: these are the reference messages of the MCMP v3 specification and of other implementations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McmpTest {
    private val mcmp = Mcmp.get(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun matchesTheReferenceMessages() {
        val time = 0x01020304L
        for ((text, wire) in listOf(
            "" to "mcmp3:XLZt\$A",
            "ok" to "mcmp3:XLZt\$APgD",
            "hello hello hello hello" to "mcmp3:XLZt\$A1[?<Nuc]\$VVB",
            "hello hello hello hello 𐍈 hello hello hello hello" to "mcmp3:XLZt\$A2[=K0[`SEDWTc`fvNVp/P8~fNA",
            "Привет, как дела?" to "mcmp3:XLZt\$AT|.nTIA",
            "ok 👍" to "mcmp3:XLZt\$A5Fr^l"
        )) {
            assertEquals(wire, McmpV3.text(mcmp, McmpMessage(text, time)))
            assertEquals(McmpMessage(text, time), McmpV3.fromText(mcmp, wire, 0))
        }
    }

    @Test
    fun readsMessagesOfOtherApps() {
        val vectors = JSONObject(javaClass.getResource("/mesh/mcmp.json")!!.readText()).getJSONArray("decode")
        assertTrue(vectors.length() > 0)
        for (i in 0 until vectors.length()) vectors.getJSONObject(i).let {
            assertEquals(it.getString("expected"), McmpV3.fromText(mcmp, it.getString("encoded"), 5)?.text)
        }
    }

    @Test
    fun everyTextComesBackTheSame() {
        for (text in listOf("On se retrouve à l'école à 17 h, apporte l'eau 💧", "日本語", "\u0001x", "a", "🧑‍🚒🇨🇦", "m:45.501712,-73.567312|Alex|r1", "x".repeat(400))) {
            val m = McmpMessage(text, 1_790_000_000, "Zoé")
            assertEquals(m, McmpV3.read(mcmp, McmpV3.body(mcmp, m)))
        }
        val long = "Meet at the community centre at noon. Bring water, the radio and the first aid kit. If the bridge is closed, take the north road."
        assertTrue(mcmp.compress(long).size < long.length / 2)
    }

    @Test
    fun damagedOrOrdinaryTextIsNotTakenForCompressed() {
        assertNull(McmpV3.fromText(mcmp, "hello", 0))
        assertNull(McmpV3.fromText(mcmp, "mcmp3: is a format", 0))
        assertNull(McmpV3.fromText(mcmp, "mcmp3:A", 0))
        assertNull(McmpV3.fromText(mcmp, "mcmp2:zzz", 0))
    }
}
