package com.example

import com.example.data.local.ChatMessage
import com.example.data.local.MessageFile
import com.example.data.local.Sent
import com.example.data.repository.Conversation
import com.example.data.repository.RichMessages
import com.example.data.repository.RichMessages.Part
import com.example.data.repository.SharedPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as in the Hub's test/richmessages.test.mjs. The hashes come from MeshCore Open's own algorithm (Dart). */
class RichMessagesTest {
    private var last = 0L
    private fun say(from: String, time: Long, text: String, file: MessageFile? = null) = ChatMessage(++last, "family", "u$last", false, from, time, text, file, Sent.NO, Sent.NO, "", false, "")
    private fun seen(c: Conversation) = c.messages.map { m -> m.text to c.reactions[m.id].orEmpty().joinToString { "${it.from} ${it.emoji}" } }

    @Test
    fun aReactionNamesItsMessageAsMeshCoreOpenDoes() {
        assertEquals(184, RichMessages.REACTIONS.size)
        assertEquals(listOf(1, 170824770, 561341400), listOf("", "a", "1745699301AliceHi ru").map(RichMessages::dartHash))
        for ((said, hash) in listOf(
            Triple(1745699301L, "Alice", "Hello world") to "65e4", Triple(1745699301L, "Alice", "Hi") to "ba19", Triple(1745699301L, null, "Hello world") to "d134", Triple(1745699301L, null, "") to "1f76",
            Triple(1699999999L, "Bob 📻", "📻 radio check") to "9af6", Triple(1699999999L, "Zoé", "café ☕ time") to "8e00", Triple(1756300000L, null, "💀💀💀") to "dbe6", Triple(1756300000L, "日本語", "こんにちは世界") to "98c7"
        )) assertEquals(hash, RichMessages.hash(said.first, said.second, said.third))
        assertEquals("65e4", RichMessages.hash(1745699301, "Alice", "@[Bob] >earlier\nHello world"))
        val m = say("Alice", 1745699301, "Hello world")
        assertEquals("r:65e4:00", RichMessages.reactionText(m, "👍", false))
        assertEquals("r:d134:06", RichMessages.reactionText(m, "😀", true))
        assertEquals("r:65e4:ff", RichMessages.reactionText(m, null, false))
        assertThrows(IllegalArgumentException::class.java) { RichMessages.reactionText(m, "🦄", false) }
        assertEquals("🚀", RichMessages.emojiOf("r:65e4:b7"))
        assertEquals(null, RichMessages.emojiOf("r:65e4:b8"))
        assertFalse(RichMessages.isReaction("r:65e4:0") || RichMessages.isReaction("hey r:65e4:00"))
    }

    @Test
    fun everyoneHasOneReactionToAMessage() {
        val a = say("Alex", 1000, "Hello all"); val b = say("Sam", 1001, "Hi"); val file = say("Sam", 1002, "", MessageFile("x", "image/webp", 1, "t", null, 1))
        fun to(m: ChatMessage, e: String?) = RichMessages.reactionText(m, e, false)
        val all = listOf(a, b, file, say("Sam", 1003, to(a, "👍")), say("Kim", 1004, to(a, "👍")), say("sam", 1005, to(a, "🔥")), say("Kim", 1006, to(b, "😂")), say("Kim", 1007, to(b, null)), say("Alex", 1008, to(file, "🎉")), say("Kim", 1009, "r:0000:00"))
        assertEquals(listOf("Hello all" to "Kim 👍, sam 🔥", "Hi" to "", "" to "Alex 🎉"), seen(RichMessages.withReactions(all, false)))
        val other = say("Kim", 1010, to(a.copy(from = "Alex radio"), "👏"))
        assertEquals(listOf("Hello all" to "Kim 👏"), seen(RichMessages.withReactions(listOf(a, other), false) { if (it == "Alex") listOf("Alex radio") else emptyList() }))
    }

    @Test
    fun betweenTwoPeopleAReactionIsToTheOther() {
        val a = say("Alex", 1000, "Hello").copy(mine = true); val b = say("Sam", 1000, "Hello")
        assertEquals(listOf("Hello" to "Sam 👍", "Hello" to ""), seen(RichMessages.withReactions(listOf(a, b, say("Sam", 1001, RichMessages.reactionText(a, "👍", true))), true)))
    }

    @Test
    fun aPlaceGoesAloneOrWithAText() {
        val place = SharedPlace(45.5017, -73.5673, "ABCD")
        assertEquals("m:45.501700,-73.567300|AB CD|poi", RichMessages.placeText(place.copy(label = " AB|CD \n")))
        assertEquals("" to place, RichMessages.splitPlace(RichMessages.placeText(place)))
        assertEquals("Hey all,\njoin me here" to place, RichMessages.splitPlace("Hey all,\njoin me here\n${RichMessages.placeText(place)}"))
        assertEquals("" to SharedPlace(45.5, -73.5, ""), RichMessages.splitPlace("m:45.5,-73.5"))
        for (t in listOf("m:95.5,-73.5|x|", "see m:45.5,-73.5|x|", "Hello")) assertEquals(t to null, RichMessages.splitPlace(t))
        assertEquals("Join me 📍 ABCD", RichMessages.oneLine(say("Alex", 1, "Join me\n${RichMessages.placeText(place)}")))
    }

    @Test
    fun positionsTypedInATextAreFound() {
        fun at(t: String) = RichMessages.findPositions(t).mapNotNull { p -> p.at?.let { "%s = %.3f %.3f".format(java.util.Locale.US, p.text, it.first, it.second) } }
        assertEquals(listOf(Part("Join me at "), Part("45.5017, -73.5673", 45.5017 to -73.5673), Part(". Bring water")), RichMessages.findPositions("Join me at 45.5017, -73.5673. Bring water"))
        assertEquals(listOf("45.5017 N, 73.5673 W = 45.502 -73.567", "48.8584 2.2946 = 48.858 2.295"), at("at 45.5017 N, 73.5673 W or 48.8584 2.2946"))
        assertEquals(listOf("18T XR 11928 39683 = 45.502 -73.567"), at("grid 18T XR 11928 39683 now"))
        for (t in listOf("It costs 12.50, 13.75", "v1.234.567 8.901", "On 2026-12-30 at 10.30", "99.1234, 200.1234", "10 ELM 55", "Call 514 555 1234", "")) assertEquals(t, emptyList<String>(), at(t))
    }

    @Test
    fun aFewEmojisAreShownLarge() {
        assertTrue(RichMessages.onlyEmojis("👍") && RichMessages.onlyEmojis("❤️ 🖐🏽 👨‍👩‍👧"))
        assertFalse(RichMessages.onlyEmojis("ok 👍") || RichMessages.onlyEmojis("12") || RichMessages.onlyEmojis(""))
    }
}
