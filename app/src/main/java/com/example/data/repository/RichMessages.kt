package com.example.data.repository

import com.example.data.local.ChatMessage
import com.example.data.local.ReadyCalc
import java.util.Locale

/** What somebody answered a message with. [message] is the one that carries it. */
data class Reaction(val emoji: String, val from: String, val mine: Boolean, val message: ChatMessage)

/** The messages of a conversation without its reactions, oldest first, and the reactions to each by its id. */
data class Conversation(val messages: List<ChatMessage>, val reactions: Map<Long, List<Reaction>>)

/** A place that goes with a message. */
data class SharedPlace(val lat: Double, val lon: Double, val label: String)

/**
 * What a message can hold besides text: a reaction to another message, and a place. Both are ordinary messages, in the forms that MeshCore Open uses, so they go
 * wherever messages go and other apps understand them. Ported from the Hub's `shared/richmessages.mjs`: change both, and keep the cases in both test files the same.
 */
object RichMessages {
    // ---- reactions: r:<hash of the message>:<emoji> ----

    /** The order is part of the form: a reaction says the place of its emoji in this list. Some are in it twice. */
    val EMOJI_GROUPS: List<Pair<String, List<String>>> = listOf(
        "Quick" to "👍 ❤️ 😂 🎉 👏 🔥",
        "Smileys" to "😀 😃 😄 😁 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🥸 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶",
        "Hands" to "👍 👎 👊 ✊ 🤛 🤜 🤞 ✌️ 🤟 🤘 👌 🤌 🤏 👈 👉 👆 👇 ☝️ 👋 🤚 🖐️ ✋ 🖖 👏 🙌 👐 🤲 🤝 🙏 ✍️ 💅 🤳 💪",
        "Hearts" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❤️‍🔥 ❤️‍🩹 💕 💞 💓 💗 💖 💘 💝 💟 💌 💢 💥 💫 💦 💨 🕳️ 💬 👁️‍🗨️ 🗨️ 🗯️ 💭",
        "Things" to "🎉 🎊 🎈 🎁 🎀 🪅 🪆 🏆 🥇 🥈 🥉 ⚽ ⚾ 🥎 🏀 🏐 🏈 🏉 🎾 🥏 🎳 🏏 🏑 🏒 🥍 🏓 🏸 🥊 🥋 🥅 ⛳ 🔥 ⭐ 🌟 ✨ ⚡ 💡 🔦 🏮 🪔 📱 💻 ⌚ 📷 📺 📻 🎵 🎶 🚀"
    ).map { (name, all) -> name to all.split(' ') }
    val REACTIONS = EMOJI_GROUPS.flatMap { it.second }
    val QUICK get() = EMOJI_GROUPS[0].second
    /** No emoji: takes the reaction back. Only Ready knows this one. */
    private const val NONE = "ff"
    private val REACTION = Regex("r:([0-9a-f]{4}):([0-9a-f]{2})")
    private val REPLY = Regex("@\\[[^\\]]+]\\s+([\\s\\S]+)")

    /** Dart's String.hashCode, as MeshCore Open is written in Dart. */
    fun dartHash(s: String): Int {
        var h = 0
        for (c in s) { h += c.code; h += h shl 10; h = h xor (h ushr 6) }
        h += h shl 3; h = h xor (h ushr 11); h += h shl 15
        return (h and 0x3fffffff).let { if (it == 0) 1 else it }
    }

    /** MeshCore Open hashes a reply in a group without whom and what it answers. */
    private fun bare(text: String): String {
        val said = REPLY.matchEntire(text)?.groupValues?.get(1) ?: return text
        val end = said.indexOf('\n')
        return if (said.startsWith(">") && end > 1) said.substring(end + 1) else said
    }

    /** Which message a reaction is about. [from]: null between two people. A file counts as "file:". */
    fun hash(time: Long, from: String?, text: String) = "%04x".format(dartHash("$time${from.orEmpty()}${(if (from == null) text else bare(text)).take(5)}") and 0xffff)
    private fun hash(m: ChatMessage, from: String?) = hash(m.time, from, if (m.file != null) "file:" else m.text)

    /** The message that reacts to [m]. [emoji]: null to take the reaction back. */
    fun reactionText(m: ChatMessage, emoji: String?, direct: Boolean): String {
        val i = if (emoji == null) NONE else "%02x".format(REACTIONS.indexOf(emoji).also { require(it >= 0) { "This emoji cannot be used to react" } })
        return "r:${hash(m, if (direct) null else m.from)}:$i"
    }
    fun isReaction(text: String) = REACTION.matches(text)
    fun isReaction(m: ChatMessage) = m.file == null && isReaction(m.text)
    /** Its emoji; null when it takes one back or is not known here. */
    fun emojiOf(text: String): String? = REACTION.matchEntire(text)?.groupValues?.get(2)?.takeIf { it != NONE }?.let { REACTIONS.getOrNull(it.toInt(16)) }
    private fun takesBack(text: String) = text.endsWith(":$NONE")

    /**
     * Sorts out one conversation, given oldest first. Each person has one reaction to a message, the last one. One whose message is not here is left out.
     * [names]: what else somebody may be called, such as the name of their radio.
     */
    fun withReactions(all: List<ChatMessage>, direct: Boolean, names: (String) -> List<String> = { emptyList() }): Conversation {
        val messages = all.filterNot(::isReaction)
        if (messages.size == all.size) return Conversation(messages, emptyMap())
        // The newest is last, and is meant when two have the same hash.
        val byHash = HashMap<String, MutableList<ChatMessage>>()
        for (m in messages) for (from in if (direct) listOf(null) else listOf(m.from) + names(m.from)) byHash.getOrPut(hash(m, from)) { mutableListOf() }.add(m)
        val given = HashMap<Long, LinkedHashMap<String, Reaction>>()
        for (r in all) {
            if (!isReaction(r)) continue
            // Between two people, a reaction is always to what the other one wrote.
            val to = byHash[r.text.substring(2, 6)]?.lastOrNull { !direct || it.mine != r.mine } ?: continue
            val emoji = emojiOf(r.text)
            if (emoji == null && !takesBack(r.text)) continue
            val of = given.getOrPut(to.id) { LinkedHashMap() }
            val who = MessageIds.personKey(r.from)
            of.remove(who)
            if (emoji != null) of[who] = Reaction(emoji, r.from, r.mine, r)
        }
        return Conversation(messages, given.mapValues { it.value.values.toList() })
    }

    // ---- places: m:<lat>,<lon>|<label>|<flags>, alone or as the last line of a text ----

    fun placeText(p: SharedPlace) = String.format(Locale.US, "m:%.6f,%.6f|%s|poi", p.lat, p.lon, p.label.replace(Regex("[|\\s]+"), " ").trim().take(80))

    /** A text and the place sent with it. */
    fun splitPlace(message: String): Pair<String, SharedPlace?> {
        val text = message.trim()
        val at = text.lastIndexOf('\n')
        val p = MeshPlace.parse(text.substring(at + 1)) ?: return text to null
        return (if (at < 0) "" else text.substring(0, at).trim()) to SharedPlace(p.lat, p.lon, p.label)
    }

    /** Part of a text; [at] when it is a position. */
    data class Part(val text: String, val at: Pair<Double, Double>? = null)

    // Decimal degrees with at least three decimals, or MGRS in capitals: anything looser would also find prices and dates.
    private val TYPED = Regex(
        "-?[0-9]{1,2}\\.[0-9]{3,}(?:\\s?°?\\s?[NS])?(?:\\s*,\\s*|\\s+)-?[0-9]{1,3}\\.[0-9]{3,}(?:\\s?°?\\s?[EW](?![A-Za-z]))?(?![0-9]|\\.[0-9])" +
            "|[0-9]{1,2}[C-HJ-NP-X]\\s?[A-HJ-NP-Z][A-HJ-NP-V]\\s?(?:[0-9]{4,5}\\s[0-9]{4,5}|[0-9]{6}|[0-9]{8}|[0-9]{10})(?![0-9])"
    )

    /** Cuts a text at the positions somebody typed in it. */
    fun findPositions(text: String): List<Part> = buildList {
        var done = 0
        for (m in TYPED.findAll(text)) {
            val before = text.getOrNull(m.range.first - 1)
            if (before != null && (before in 'a'..'z' || before in 'A'..'Z' || before in '0'..'9' || before in "_.-")) continue
            val at = ReadyCalc.parsePosition(m.value) ?: continue
            if (m.range.first > done) add(Part(text.substring(done, m.range.first)))
            add(Part(m.value, at))
            done = m.range.last + 1
        }
        if (done < text.length) add(Part(text.substring(done)))
    }

    /** A few emojis and nothing else: shown large. */
    fun onlyEmojis(text: String): Boolean {
        if (text.length > 24) return false
        val all = text.codePoints().toArray().filterNot { Character.isWhitespace(it) || it == 0x200d || it == 0xfe0f }
        return all.isNotEmpty() && all.all { it >= 0x1f000 || it in 0x2300..0x23ff || it in 0x2600..0x27bf || it in 0x2b00..0x2bff }
    }

    /** A message in one line, as in the list of conversations and notifications. */
    fun oneLine(m: ChatMessage): String {
        if (m.file != null) return if (m.file.mime.startsWith("image/")) "Picture" else "File: ${m.file.name}"
        val (text, place) = splitPlace(m.text)
        return listOfNotNull(text.ifEmpty { null }, place?.let { "📍 ${it.label.ifEmpty { "A place" }}" }).joinToString(" ")
    }
}
