package com.example.data.local

import org.json.JSONObject
import java.net.URLDecoder

/**
 * LibreTexts archives (made with Kiwix's mindtouch2zim): the pages are data that a script would draw. This makes ordinary
 * pages of them, with the formulas (TeX) as readable text. Ported from the Hub's `server/textbooks.mjs`: change both.
 */
class Textbook(json: String) {
    class Page(val id: String, val title: String, val path: String)

    private val site: String?
    val pages: List<Page>
    val root: Page
    private val byId = HashMap<String, Int>()
    private val byPath = HashMap<String, Page>()
    private val under = HashMap<String, MutableList<Page>>()

    init {
        val o = JSONObject(json)
        site = o.optString("libraryOnlineUrl").takeIf { it.startsWith("https://") }?.trimEnd('/')
        val a = o.getJSONArray("pages")
        pages = (0 until a.length()).map(a::getJSONObject).filter { p -> p.optString("id").let { it.isNotEmpty() && it.all(Char::isDigit) } && p.has("path") }
            .map { Page(it.optString("id"), unesc(it.optString("title").ifEmpty { it.optString("path") }), it.optString("path")) }
        pages.forEachIndexed { i, p -> byId[p.id] = i; byPath[p.path] = p }
        root = byPath[o.optString("rootPagePath")] ?: pages.first()
        for (p in pages) above(p)?.let { under.getOrPut(it.id) { ArrayList() }.add(p) }
    }

    fun page(id: String): Page? = byId[id]?.let(pages::get)

    private fun above(p: Page): Page? = if (p.path.isEmpty()) null else byPath[p.path.substringBeforeLast('/', "")]

    /**
     * A page as HTML. [body] is its stored text, if any; [up] leads from the page to the top of the archive ("../");
     * [has] tells whether the archive holds a page.
     */
    fun html(p: Page, body: String?, up: String, has: (String) -> Boolean): String {
        fun show(x: Page) = formulas(LibraryPages.escape(x.title))
        fun link(x: Page) = "<a href=\"${up}index/page_${x.id}\">${show(x)}</a>"
        val linked = HashSet<String>()
        val text = SRC.replace(LINK.replace(formulas(body.orEmpty())) { m ->
            val attrs = m.groupValues[1]
            val h = INSIDE.find(attrs) ?: return@replace m.value
            val (path, anchor) = TARGET.find(unesc(h.groupValues[1]))!!.destructured
            val to = runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
            val x = byPath[to.removeSuffix("/").replace(' ', '_')]
            if (x != null) linked.add(x.id)
            val href = if (x != null && has(x.id)) "${up}index/page_${x.id}" + (if (anchor.isEmpty()) "" else "#" + LibraryPages.escape(anchor)) else if (site != null) "$site/${LibraryPages.escape(path)}" else "#"
            "<a" + attrs.replace(h.value, " href=\"$href\"").replaceFirst(BLANK, "") + ">"
        }) { m -> m.groupValues[1] + m.groupValues[2].ifEmpty { "${up}content/" } }
        val above = generateSequence(above(p), ::above).take(20).toList().reversed()
        val inside = under[p.id].orEmpty().filter { it.id !in linked && has(it.id) }
        val at = byId.getValue(p.id)
        fun near(step: Int) = (1..20).asSequence().mapNotNull { pages.getOrNull(at + step * it) }.firstOrNull { has(it.id) }
        val before = near(-1)
        val after = near(1)
        return "<html><head><meta charset=\"utf-8\"><title>${show(p).replace(TAG, "")}</title>$STYLE</head><body>" +
            (if (above.isEmpty()) "" else "<p class=\"up\">${above.joinToString(" › ") { if (has(it.id)) link(it) else show(it) }}</p>") + "<h1>${show(p)}</h1>$text" +
            (if (inside.isNotEmpty()) "<ul>${inside.joinToString("") { "<li>${link(it)}</li>" }}</ul>" else if (text.isBlank()) "<p>This page is empty in this archive.</p>" else "") +
            "<p class=\"turn\">${before?.let { "← ${link(it)}<br>" }.orEmpty()}${after?.let { "${link(it)} →" }.orEmpty()}</p></body></html>"
    }

    /** Reads one formula. */
    private class Tex(private val s: String) {
        private var i = 0
        private fun blank() { while (i < s.length && (s[i].isWhitespace() || s[i] == '\uFEFF')) i++ }
        private fun command(): String {
            i++
            var e = i
            while (e < s.length && e < i + 40 && (s[e] in 'a'..'z' || s[e] in 'A'..'Z')) e++
            if (e == i && e < s.length) e++
            return s.substring(minOf(i, s.length), minOf(e, s.length)).also { i = minOf(e, s.length) }
        }

        /** The group that starts here as it is written, without its braces. */
        private fun raw(): String {
            blank()
            if (i >= s.length) return ""
            if (s[i] != '{') return if (s[i] == '\\') "\\" + command() else s[i++].toString()
            val from = ++i
            var depth = 1
            while (i < s.length) { if (s[i] == '\\') i++ else if (s[i] == '{') depth++ else if (s[i] == '}' && --depth == 0) break; i++ }
            return s.substring(minOf(from, s.length), minOf(i, s.length)).also { i++ }
        }
        private fun arg(depth: Int): String { blank(); return if (i >= s.length) "" else if (s[i] == '{') { i++; read(depth + 1) } else one(depth + 1) }
        private fun wrap(h: String) = if (SIMPLE.matches(h) || BRACKETED.matches(h)) h else "($h)"

        private fun one(depth: Int): String {
            if (depth > 60) { i++; return "" }
            val c = s[i]
            if (c == '{') { i++; return read(depth + 1) }
            if (c == '^' || c == '_') {
                i++
                val a = arg(depth).trim()
                val t = if (c == '^') "sup" else "sub"
                return if (a == "′") a else if (a == "∘") "°" else "<$t>$a</$t>"
            }
            if (c != '\\') { i++; return when { c == '-' -> "−"; c == '\'' -> "′"; c == '~' || c == '&' || c.isWhitespace() || c == '\uFEFF' -> " "; else -> LibraryPages.escape(c.toString()) } }
            val k = command()
            return when {
                k == "\\" || k == "newline" -> { ROW_SPACE.find(s.substring(minOf(i, s.length), minOf(s.length, i + 24)))?.let { i += it.value.length }; "<br>" }
                k in SPACES -> " "
                k in SKIPPED -> { if ((k == "left" || k == "right") && s.getOrNull(i) == '.') i++; "" }
                FRAC.matches(k) -> { val a = arg(depth); val b = arg(depth); " ${wrap(a.trim())}/${wrap(b.trim())} " }
                BINOM.matches(k) -> { val a = arg(depth); val b = arg(depth); "($a choose $b)" }
                k == "sqrt" -> {
                    var n = ""
                    blank()
                    if (s.getOrNull(i) == '[') { val e = s.indexOf(']', i); if (e > 0) { n = "<sup>${LibraryPages.escape(s.substring(i + 1, e))}</sup>"; i = e + 1 } }
                    "$n√${wrap(arg(depth).trim())}"
                }
                k in TEXT -> LibraryPages.escape(raw().replace(Regex("\\\\([%$#&_ ])"), "$1").replace(Regex("\\\\\\(|\\\\\\)|\\$"), ""))
                k in PLAIN -> arg(depth)
                k == "ce" -> chemistry(raw())
                k in MARKS -> { val a = arg(depth).trim(); if (LETTER.matches(a)) a + MARKS.getValue(k) else if ("line" in k || "bar" in k) "<span style=\"text-decoration:overline\">$a</span>" else a }
                k == "begin" || k == "end" -> { val name = raw(); if (k == "begin" && (name == "array" || name == "tabular")) { blank(); if (s.getOrNull(i) == '{') raw() }; " " }
                k == "label" -> { raw(); "" }
                k == "tag" -> " (${LibraryPages.escape(raw())})"
                k in SYMBOLS -> LibraryPages.escape(SYMBOLS.getValue(k))
                // "\sin", "\log", "\%": their own name is what is shown.
                k.length > 1 && k[0].isLetter() -> "$k "
                else -> LibraryPages.escape(k)
            }
        }

        private fun chemistry(f: String): String {
            val marked = StringBuilder()
            for ((n, c) in f.withIndex()) when (c) { '{' -> if (f.getOrNull(n - 1) == '^') marked.append('\u0001'); '}' -> marked.append('\u0002'); else -> marked.append(c) }
            return LibraryPages.escape(marked.toString()).replace("&#62;", ">").replace(Regex("<?-+>"), " → ")
                .replace(Regex("\\^(?:\u0001([^\u0002]*)\u0002|([0-9]*[+-]))")) { "<sup>${it.groupValues[1]}${it.groupValues[2]}</sup>" }
                .replace(Regex("([A-Za-z)\\]])_?(\\d+)"), "$1<sub>$2</sub>").replace(Regex("[\u0001\u0002]"), "")
        }

        fun read(depth: Int): String {
            val out = StringBuilder()
            while (i < s.length) { if (s[i] == '}') { i++; if (depth > 0) break; continue }; out.append(one(depth)) }
            return out.toString()
        }
    }

    companion object {
        private val IC = RegexOption.IGNORE_CASE
        private val TAG = Regex("<[^>]*>")
        private val ENTITY = Regex("&(#x?[0-9a-f]+|amp|lt|gt|quot|apos|nbsp);", IC)
        private val DEFINITION = Regex("\\\\(newcommand|renewcommand|def|require|DeclareMathOperator)\\b")
        private val SCRIPT = Regex("<script\\b[\\s\\S]*?</script\\s*>", IC)
        private val FORMULA = Regex("\\\\\\(([\\s\\S]{0,8000}?)\\\\\\)|\\\\\\[([\\s\\S]{0,20000}?)\\\\\\]|\\\\begin\\{((?:align|equation|gather|eqnarray|multline)\\*?)\\}[\\s\\S]{0,20000}?\\\\end\\{\\3\\}")
        private val LINK = Regex("<a\\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>", IC)
        private val INSIDE = Regex("\\shref\\s*=\\s*\"#/([^\"]*)\"", IC)
        private val TARGET = Regex("^([^?#]*)(?:\\?[^#]*?anchor=([^&#]*)|\\?[^#]*)?")
        private val BLANK = Regex("\\starget\\s*=\\s*\"[^\"]*\"", IC)
        private val SRC = Regex("(\\ssrc\\s*=\\s*\")content/(data:)?", IC)
        private val SIMPLE = Regex("^√?[\\p{L}\\p{N}\\p{M}.]*$")
        private val BRACKETED = Regex("^\\([^()]*\\)$")
        private val LETTER = Regex("^[\\p{L}\\p{N}]$")
        private val ROW_SPACE = Regex("^\\*?\\[[^\\]]{0,20}\\]")
        private val FRAC = Regex("[dtc]?frac")
        private val BINOM = Regex("[dt]?binom")
        private const val STYLE = "<style>.tex-block{display:block;text-align:center;margin:.8em 0;overflow-x:auto}table{border-collapse:collapse;display:block;overflow-x:auto}td,th{border:1px solid #ccc;padding:.25rem .5rem}.up,.turn{font-size:.9em;color:#555}.turn{border-top:1px solid #ccc;padding-top:.8rem;margin-top:2rem}.mt-sortable-listings-container{list-style:none;padding:0}.mt-sortable-listing-image img{max-width:6rem;max-height:6rem;vertical-align:middle;margin:.2rem .6rem .2rem 0}</style>"
        private val SYMBOLS = """
            alpha α beta β gamma γ delta δ epsilon ε varepsilon ε zeta ζ eta η theta θ vartheta θ iota ι kappa κ lambda λ mu μ nu ν xi ξ pi π rho ρ sigma σ tau τ upsilon υ phi φ varphi φ chi χ psi ψ omega ω
            Gamma Γ Delta Δ Theta Θ Lambda Λ Xi Ξ Pi Π Sigma Σ Phi Φ Psi Ψ Omega Ω
            times × cdot · div ÷ pm ± mp ∓ ast ∗ star ⋆ circ ∘ bullet • leq ≤ le ≤ leqslant ≤ geq ≥ ge ≥ geqslant ≥ lt < gt > ll ≪ gg ≫ neq ≠ ne ≠ approx ≈ sim ~ simeq ≃ cong ≅ equiv ≡ propto ∝
            to → rightarrow → longrightarrow → Rightarrow ⇒ implies ⇒ leftarrow ← Leftarrow ⇐ leftrightarrow ↔ Leftrightarrow ⇔ iff ⇔ mapsto ↦ uparrow ↑ downarrow ↓ rightleftharpoons ⇌
            sum ∑ prod ∏ int ∫ iint ∬ oint ∮ partial ∂ nabla ∇ infty ∞ in ∈ notin ∉ subset ⊂ subseteq ⊆ supset ⊃ cap ∩ bigcap ⋂ cup ∪ bigcup ⋃ emptyset ∅ setminus ∖ forall ∀ exists ∃ neg ¬ land ∧ wedge ∧ lor ∨ vee ∨ therefore ∴ angle ∠ perp ⊥ parallel ∥ mid | vert | degree ° prime ′
            ldots … cdots ⋯ dots … vdots ⋮ ddots ⋱ hbar ℏ ell ℓ langle ⟨ rangle ⟩ lfloor ⌊ rfloor ⌋ lceil ⌈ rceil ⌉ R ℝ N ℕ Z ℤ Q ℚ
        """.trim().split(Regex("\\s+")).chunked(2).associate { it[0] to it[1] }
        private val SPACES = setOf("quad", "qquad", ",", ";", ":", " ", "space", ">")
        private val SKIPPED = setOf("left", "right", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "middle", "displaystyle", "textstyle", "scriptstyle", "limits", "nolimits", "nonumber", "notag", "hline", "small", "large", "Large", "rm", "bf", "it", "boldmath", "!", "mathstrut")
        private val PLAIN = setOf("mathrm", "mathbf", "mathbb", "mathscr", "mathcal", "mathfrak", "mathit", "mathsf", "boldsymbol", "bs", "pmb", "operatorname", "underbrace", "overbrace", "boxed", "cancel", "PageIndex", "phantom")
        private val TEXT = setOf("text", "textbf", "textit", "textrm", "mbox", "textnormal")
        private val MARKS = mapOf("bar" to "\u0304", "overline" to "\u0304", "hat" to "\u0302", "widehat" to "\u0302", "tilde" to "\u0303", "widetilde" to "\u0303", "vec" to "\u20d7", "dot" to "\u0307", "ddot" to "\u0308")

        private fun unesc(s: String) = ENTITY.replace(s) { m ->
            val e = m.groupValues[1].lowercase()
            if (e[0] == '#') (if (e.startsWith("#x")) e.drop(2).toIntOrNull(16) else e.drop(1).toIntOrNull())?.takeIf { it in 1..0x10ffff }?.let { String(Character.toChars(it)) }.orEmpty()
            else mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ").getValue(e)
        }

        /** A formula in TeX as HTML text: "\frac{a+1}{2}" is "(a+1)/2", powers and indexes are raised and lowered. */
        fun tex(source: String): String {
            val s = unesc(source.replace(TAG, " "))
            // Definitions for other formulas: nothing to show.
            if (DEFINITION.containsMatchIn(s)) return ""
            return Tex(s).read(0).replace(Regex(" {2,}"), " ").replace(Regex("^(\\s|<br>)+|(\\s|<br>)+$"), "")
        }

        /** A page's own HTML with its formulas as text and without its scripts. */
        fun formulas(html: String): String = FORMULA.replace(SCRIPT.replace(html, "")) { m ->
            val inline = m.groups[1]?.value
            val t = tex(inline ?: m.groups[2]?.value ?: m.value)
            if (t.isEmpty()) "" else if (inline != null) "<span class=\"tex\">$t</span>" else "<span class=\"tex-block\">$t</span>"
        }
    }
}
