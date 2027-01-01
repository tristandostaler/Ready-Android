package com.example.bitchat

import com.example.mesh.hex
import com.example.mesh.unhex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

/** Against the test vectors of the Bitchat apps themselves (`docs/wire-format-test-vectors.json` and the Noise vectors of permissionlesstech/bitchat). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BitPacketTest {
    private fun text(name: String) = javaClass.getResource("/bitchat/$name")!!.readText()
    private val v = JSONObject(text("wire.json"))
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.bytes(k: String) = if (isNull(k) || !has(k)) null else getString(k).unhex()
    private fun JSONObject.route() = optJSONArray("route")?.let { r -> (0 until r.length()).map { r.getString(it).unhex() } }.orEmpty()

    @Test fun framesAreTheSameAsInBitchat() {
        for (f in v.getJSONObject("binaryProtocol").getJSONArray("frames").objects()) {
            val p = BitPacket(f.getInt("type"), f.getInt("ttl"), f.getLong("timestampMillis"), f.bytes("senderID")!!, f.bytes("recipientID"), f.bytes("payloadHex")!!, f.bytes("signatureHex"), f.getInt("version"), f.route(), f.getBoolean("isRSR"))
            val name = f.getString("name")
            assertEquals(name, f.getString("unpaddedHex"), p.encode().hex())
            assertEquals(name, f.getString("paddedHex"), BitPacket.pad(p.encode(), BitPacket.wireBlock(p.encode().size)).hex())
            for (form in listOf("unpaddedHex", "paddedHex")) {
                val back = BitPacket.decode(f.bytes(form)!!)!!
                assertEquals(f.getString("unpaddedHex"), back.encode().hex())
                assertEquals(f.getString("unpaddedHex").length / 2, BitPacket.length(f.bytes(form)!!))
            }
            // Cut off anywhere, it is not a packet, and nothing worse.
            f.bytes("unpaddedHex")!!.let { b -> for (n in 0 until b.size) assertNull(BitPacket.decode(b.copyOf(n))) }
        }
    }

    @Test fun signaturesHoldAcrossPhonesInBetween() {
        val key = v.getJSONObject("inputs").bytes("signingPublicKey")!!
        for (c in v.getJSONObject("wirePayloadInterop").getJSONArray("cases").objects()) {
            val p = BitPacket.decode(c.bytes("wireFrameHex")!!)!!
            val name = c.getString("name")
            assertEquals(name, c.getString("payloadUTF8"), p.payload.toString(Charsets.UTF_8))
            assertEquals(name, c.getString("signingPreimageHex"), p.signed().hex())
            assertTrue(name, BitIdentity.verify(p, key))
            val on = p.with(ttl = c.getInt("relayTTL"), syncReply = c.getBoolean("relayIsRSR"))
            assertEquals(name, c.getString("relayedWireFrameHex"), on.encode().hex())
            assertTrue(name, BitIdentity.verify(BitPacket.decode(on.encode())!!, key))
            val forged = BitPacket(p.type, p.ttl, p.time + 1, p.sender, p.recipient, p.payload, p.signature, p.version, p.route)
            assertFalse(name, BitIdentity.verify(forged, key))
        }
        val id = BitIdentity(ByteArray(32) { 7 }, v.getJSONObject("inputs").bytes("signingSeed")!!)
        assertArrayEquals(key, id.signing)
        val long = id.sign(BitPacket(BitType.MESSAGE, 7, 1_764_460_800_000, id.idBytes, null, "the same words again and again ".repeat(20).toByteArray()))
        assertTrue("compressed", long.encode().size < 300)
        assertTrue(BitIdentity.verify(BitPacket.decode(long.encode())!!, id.signing))
    }

    @Test fun whatIsInside() {
        val pad = v.getJSONObject("padding")
        for (s in pad.getJSONArray("signingBlockSizes").objects()) assertEquals(s.getInt("targetLength"), BitPacket.signingBlock(s.getInt("inputLength")))
        for (s in pad.getJSONArray("wireBlockSizes").objects()) assertEquals(s.getInt("targetLength"), BitPacket.wireBlock(s.getInt("inputLength")))
        for (s in pad.getJSONArray("pkcs7Samples").objects()) assertEquals(s.getString("paddedHex"), BitPacket.pad(s.bytes("inputHex")!!, s.getInt("targetLength")).hex())
        for (c in v.getJSONObject("peerCapabilities").getJSONArray("cases").objects()) { assertEquals(c.getString("encodedHex"), littleEndian(c.getLong("rawValue")).hex()); assertEquals(c.getLong("rawValue"), fromLittleEndian(c.bytes("encodedHex")!!)) }
        for (c in v.getJSONObject("announcementPacket").getJSONArray("cases").objects()) {
            val a = Announcement.decode(c.bytes("encodedHex")!!)!!
            assertEquals(c.getString("nickname"), a.name); assertEquals(c.getString("noisePublicKey"), a.noise.hex()); assertEquals(c.getString("signingPublicKey"), a.signing.hex())
            if (!c.has("bridgeGeohash")) assertEquals(c.getString("encodedHex"), a.encode().hex())
            else { assertEquals(2, a.neighbours.size); assertEquals(c.getLong("capabilitiesRawValue"), a.can); assertTrue(c.getString("encodedHex").startsWith(a.encode().hex())) }
        }
        val state = v.getJSONObject("authenticatedPeerStatePacket")
        assertEquals("21" + state.getString("encodedHex"), BitInside.state(state.getLong("capabilitiesRawValue"), state.bytes("signingPublicKey")!!).hex())
        assertEquals(state.getLong("capabilitiesRawValue"), BitInside.readState(state.bytes("encodedHex")!!)!!.first)
        val m = v.getJSONObject("privateMessagePacket")
        assertEquals("01" + m.getString("encodedHex"), BitInside.message(m.getString("messageID"), m.getString("content"), false).hex())
        assertEquals(m.getString("messageID") to m.getString("content"), BitInside.readMessage(m.bytes("encodedHex")!!))
        val long = "é".repeat(3000)
        assertEquals("x" to long, BitInside.readMessage(BitInside.message("x", long, true).let { it.copyOfRange(1, it.size) }))
        val f = v.getJSONObject("filePacket")
        assertEquals(f.getString("encodedHex"), BitFile(f.getString("fileName"), f.getString("mimeType"), f.bytes("contentHex")!!).encode().hex())
        assertEquals(f.getString("fileName"), BitFile.decode(f.bytes("encodedHex")!!)!!.name)
        val id = v.getJSONObject("peerID")
        assertEquals(id.getString("fingerprintHex"), BitIdentity.fingerprint(id.bytes("publicKeyHex")!!))
    }

    @Test fun piecesOfAPacket() {
        val f = v.getJSONObject("fragmentation")
        val parts = f.getJSONArray("fragmentPayloadsHex").let { a -> (0 until a.length()).map { BitPiece.read(a.getString(it).unhex())!! } }
        assertEquals(listOf(0, 1, 2), parts.map { it.index })
        assertEquals(f.getString("fragmentIDHex"), parts[0].id)
        assertEquals(f.getString("innerFrameHex"), parts.fold(ByteArray(0)) { a, p -> a + p.data }.hex())
        val big = BitPacket(BitType.ENCRYPTED, 7, 5, ByteArray(8) { 1 }, ByteArray(8) { 2 }, ByteArray(100_000).also { java.util.Random(1).nextBytes(it) })
        val cut = BitPiece.cut(big, ByteArray(8) { 9 })
        assertTrue(cut.size <= BitPiece.MOST && cut.all { it.encode().size <= BitPiece.ROOM })
        assertArrayEquals(big.encode(), cut.fold(ByteArray(0)) { a, p -> a + BitPiece.read(p.payload)!!.data })
    }

    @Test fun theEncryptionIsNoise() {
        for (t in JSONArray(text("noise.json")).objects()) {
            val a = NoiseHandshake(true, t.bytes("init_static")!!, t.bytes("init_prologue")!!, t.bytes("init_ephemeral")!!)
            val b = NoiseHandshake(false, t.bytes("resp_static")!!, t.bytes("resp_prologue")!!, t.bytes("resp_ephemeral")!!)
            val m = t.getJSONArray("messages").objects()
            for (i in 0..2) {
                val (from, to) = if (i % 2 == 0) a to b else b to a
                val c = from.write(m[i].bytes("payload")!!)
                assertEquals(m[i].getString("ciphertext"), c.hex())
                assertEquals(m[i].getString("payload"), to.read(c).hex())
            }
            if (t.has("handshake_hash")) assertEquals(t.getString("handshake_hash"), a.hash.hex())
            val s = a.session(); val r = b.session()
            m.drop(3).forEachIndexed { i, x ->
                // The initiator and the other take turns, and here each message has its number in front.
                val (from, to) = if (i % 2 == 0) r to s else s to r
                val c = from.seal(x.bytes("payload")!!)
                assertEquals(x.getString("ciphertext"), c.copyOfRange(4, c.size).hex())
                assertEquals(x.getString("payload"), to.open(c).hex())
            }
        }
    }

    @Test fun messagesInAnyOrderButOnlyOnce() {
        val a = NoiseHandshake(true, ByteArray(32) { 3 }); val b = NoiseHandshake(false, ByteArray(32) { 4 })
        b.read(a.write()); a.read(b.write()); b.read(a.write())
        val s = a.session(); val r = b.session()
        val all = (0 until 2000).map { s.seal(byteArrayOf(it.toByte())) }
        fun refused(i: Int) = try { r.open(all[i]); false } catch (_: GeneralSecurityException) { true }
        for (i in listOf(5, 3, 4, 900, 0, 1023)) assertEquals(i.toByte(), r.open(all[i]).single())
        for (i in listOf(5, 3, 900, 0, 1023)) assertTrue("$i twice", refused(i))
        assertFalse(refused(1)); assertFalse(refused(1999)); assertTrue("too old", refused(900)); assertTrue("too old", refused(975)); assertFalse(refused(976)); assertTrue(refused(1023)); assertTrue(refused(976))
        val bad = all[1500].clone().also { it[10] = (it[10] + 1).toByte() }
        assertTrue(try { r.open(bad); false } catch (_: GeneralSecurityException) { true })
        assertFalse("a bad copy spoils nothing", refused(1500))
    }

    @Test fun onlyTheFamilyReadsItsMark() {
        val key = "ab".repeat(16); val noise = ByteArray(32) { 1 }
        val m = BitFamily.mark(key, noise, "Zoé Roy")
        assertEquals("Zoé Roy", BitFamily.name(key, noise, m))
        assertNull("another family", BitFamily.name("ac".repeat(16), noise, m))
        assertNull("copied by another phone", BitFamily.name(key, ByteArray(32) { 2 }, m))
        assertArrayEquals(m, BitFamily.mark(key, noise, "Zoé Roy"))
    }

    @Test fun whatIsHereAndWhatIsNot() {
        val ids = (0 until 500).map { sha256("$it".toByteArray()).copyOf(16) to 10_000L - it }
        val few = BitSync.decode(BitSync.of(ids.take(50), 0b11).encode())!!
        assertNull(few.since)
        assertTrue(ids.take(50).all { few.has(it.first) })
        assertTrue("few mistakes", ids.drop(50).count { few.has(it.first) } < 20)
        assertTrue(few.wants(BitType.MESSAGE) && few.wants(BitType.ANNOUNCE) && !few.wants(BitType.FILE))
        val many = BitSync.of(ids, 0b11)
        assertNotNull(many.since); assertTrue(many.data.size <= 256)
        assertTrue(ids.filter { it.second >= many.since!! }.all { many.has(it.first) })
    }
}
