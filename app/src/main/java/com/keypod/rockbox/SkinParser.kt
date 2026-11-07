package com.keypod.rockbox

/*
 * Rockbox theme language parser, ported from Rockbox's lib/skin_parser (GPL-2.0-or-later).
 * It builds the same tree as Rockbox: viewports of lines, lines of text, tags and
 * conditionals, sublines (";") that take turns. Rockbox rejects a skin with an unknown tag;
 * here unknown tags are skipped so themes made for other builds still show.
 */

class TagInfo(val name: String, val params: String, val nobreak: Boolean = false, val feature: Boolean = false)

private fun T(name: String, params: String, nobreak: Boolean = false, feature: Boolean = false) = TagInfo(name, params, nobreak, feature)

/** Rockbox's tag table (lib/skin_parser/tag_table.c). */
val TAGS: List<TagInfo> = listOf(
    T("ac", ""),
    T("al", ""),
    T("aL", ""),
    T("ar", ""),
    T("aR", ""),
    T("ax", ""),
    T("if", "TS[ITS]|D"),
    T("and", "T*"),
    T("or", "T*"),
    T("fb", ""),
    T("fc", ""),
    T("ff", ""),
    T("fk", ""),
    T("fm", ""),
    T("fn", ""),
    T("fp", ""),
    T("fs", ""),
    T("fv", ""),
    T("d", "I"),
    T("ft", "F|[is]"),
    T("Fb", ""),
    T("Fc", ""),
    T("Ff", ""),
    T("Fk", ""),
    T("Fm", ""),
    T("Fn", ""),
    T("Fp", ""),
    T("Fs", ""),
    T("Fv", ""),
    T("D", "I"),
    T("xl", "SF|[IP][IP]I", nobreak = true),
    T("xd", "S|[IT]I"),
    T("X", "f", nobreak = true),
    T("x", "SF|II", nobreak = true),
    T("x9", "S"),
    T("Vd", "S"),
    T("VI", "S"),
    T("Vp", "IC", nobreak = true),
    T("Vf", "s", nobreak = true),
    T("Vb", "s", nobreak = true),
    T("Vs", "S|s"),
    T("Vg", "SS|s", nobreak = true),
    T("VB", "", nobreak = true),
    T("Vl", "S[IP][IP][ip][ip]i"),
    T("Vi", "s[IP][IP][ip][ip]i"),
    T("V", "[IP][IP][ip][ip]i"),
    T("bl", "?[iP][iP][iP][iP]|s*"),
    T("bv", ""),
    T("bt", ""),
    T("bs", ""),
    T("bc", ""),
    T("bp", ""),
    T("bu", ""),
    T("cc", "", feature = true),
    T("cd", ""),
    T("ce", ""),
    T("cf", ""),
    T("cH", ""),
    T("ck", ""),
    T("cI", ""),
    T("cl", ""),
    T("cm", ""),
    T("cM", ""),
    T("cS", ""),
    T("cy", ""),
    T("cY", ""),
    T("cP", ""),
    T("cp", ""),
    T("ca", ""),
    T("cb", ""),
    T("cu", ""),
    T("cw", ""),
    T("ia", ""),
    T("ic", ""),
    T("id", ""),
    T("iA", ""),
    T("iG", ""),
    T("ig", ""),
    T("ik", ""),
    T("in", ""),
    T("it", ""),
    T("iv", ""),
    T("iy", ""),
    T("iC", ""),
    T("Ia", ""),
    T("Ic", ""),
    T("Id", ""),
    T("IA", ""),
    T("IG", ""),
    T("Ig", ""),
    T("Ik", ""),
    T("In", ""),
    T("It", ""),
    T("Iv", ""),
    T("Iy", ""),
    T("IC", ""),
    T("Sp", ""),
    T("Ss", ""),
    T("lh", ""),
    T("mh", ""),
    T("mr", ""),
    T("mm", ""),
    T("mp", ""),
    T("mv", "|D"),
    T("pm", ""),
    T("pL", "?[iP][iP][iP][iP]|s*"),
    T("pR", "?[iP][iP][iP][iP]|s*"),
    T("pf", ""),
    T("pb", "?[iP][iP][iP][iP]|s*"),
    T("pv", "?[iP][iP][iP][iP]|s*"),
    T("px", ""),
    T("pc", ""),
    T("pr", ""),
    T("pt", ""),
    T("Pt", ""),
    T("pS", "|D"),
    T("pE", "|D"),
    T("pp", ""),
    T("pP", "?[iP][iP][iP][iP]|s*"),
    T("pe", ""),
    T("pn", ""),
    T("ps", ""),
    T("pX", "?[iP][iP][iP][iP]|s*"),
    T("rp", ""),
    T("rr", ""),
    T("ra", ""),
    T("rg", ""),
    T("xf", ""),
    T("tp", "", feature = true),
    T("tt", ""),
    T("tm", ""),
    T("ts", ""),
    T("ta", ""),
    T("tb", ""),
    T("tf", ""),
    T("tr", "?[iP][iP][iP][iP]|s*"),
    T("tl", ""),
    T("th", ""),
    T("Ti", ""),
    T("Tn", ""),
    T("Tf", ""),
    T("Tc", ""),
    T("tx", ""),
    T("ty", ""),
    T("tz", ""),
    T("s", ""),
    T("t", "D|d"),
    T("we", "", nobreak = true),
    T("wd", "", nobreak = true),
    T("wi", "", nobreak = true),
    T("Fl", "IF|I", nobreak = true),
    T("Cl", "[iP][iP][iP][iP]|ss", nobreak = true),
    T("Cd", ""),
    T("C", ""),
    T("Lt", ""),
    T("LT", "|IS"),
    T("LR", ""),
    T("LC", ""),
    T("LN", ""),
    T("Li", ""),
    T("LI", "|IS"),
    T("Lb", "Sii|S"),
    T("Lc", ""),
    T("LB", "?[iP][iP][iP][iP]|s*"),
    T("QT", ""),
    T("Qt", ""),
    T("QR", ""),
    T("Qr", ""),
    T("QB", ""),
    T("Qb", ""),
    T("QL", ""),
    T("Ql", ""),
    T("St", "[Sip]|[ip][ip][ip]s*"),
    T("Sx", "S"),
    T("Sr", ""),
    T("Tl", "|[SD]D"),
    T("T", "[Sip][ip][ip][ip][Sip]|S*", nobreak = true),
    T("Tp", ""),
    T("cs", ""),
    T("Rp", "", feature = true),
    T("Rr", ""),
    T("Rf", ""),
    T("Re", ""),
    T("Rb", ""),
    T("Rm", ""),
    T("Rs", ""),
    T("Rn", ""),
    T("Rh", ""),
    T("RS", ""),
    T("RP", ""),
    T("Rc", ""),
    T("Rt", ""),
    T("Rw", ""),
    T("Ri", ""),
    T("Rg", ""),
    T("vs", "SSi|I"),
    T("vg", "S"),
    T("vl", "S|D"),
    T("ss", "IiT|s"),
    T("dr", "[IP][IP][ip][ip]|ss"),
)

private val TAGS_BY_NAME = TAGS.associateBy { it.name }

/** Longest match first, like find_tag(): three, then two, then one letter. */
fun findTag(s: String, at: Int): TagInfo? {
    for (n in 3 downTo 1) {
        if (at + n > s.length) continue
        TAGS_BY_NAME[s.substring(at, at + n)]?.let { return it }
    }
    return null
}

private const val ESCAPES = "%(,);#<|>"

sealed class Param
class PInt(val n: Int) : Param()
/** decimal and percent are stored as tenths, like Rockbox (1.5 -> 15) */
class PDec(val tenths: Int) : Param()
class PPct(val tenths: Int) : Param()
class PStr(val s: String) : Param()
class PCode(val node: Node) : Param()
object PDefault : Param()

sealed class Node
class Text(val s: String) : Node()
class Tag(val info: TagInfo, val params: List<Param>) : Node() {
    val name get() = info.name
    /** parse-time data the renderer attaches (images, bars, fonts ...) */
    var data: Any? = null
    fun str(i: Int): String? = (params.getOrNull(i) as? PStr)?.s
    fun int(i: Int): Int? = when (val p = params.getOrNull(i)) { is PInt -> p.n; else -> null }
}
class Line(val items: List<Node>) : Node()
/** sublines that take turns, each shown for its %t time */
class Alternator(val lines: List<Line>) : Node() {
    var current = -1
    var nextChange = 0L
}
class Cond(val tag: Tag, val branches: List<Node>) : Node() {
    var last = -1
}
/** [inline]: the first line shares the viewport tag's source line (its %Vf/%Vb set the defaults) */
class Viewport(val tag: Tag?, val lines: List<Node>, val inline: Boolean = false) : Node()

class SkinParseException(msg: String) : Exception(msg)

class SkinParser(src: String) {
    private val s = src.replace("\r\n", "\n").replace('\r', '\n')
    private var i = 0
    private val n = s.length

    private fun at(k: Int = i): Char = if (k < n) s[k] else '\u0000'

    fun parse(): List<Viewport> {
        val out = ArrayList<Viewport>()
        var guard = 0
        while (i < n) {
            val before = i
            out += viewport()
            if (i == before && ++guard > 2) i++ // never loop forever on input we don't understand
        }
        return out
    }

    private fun isViewport(k: Int): Boolean =
        at(k) == '%' && at(k + 1) == 'V' && (at(k + 2) == '(' || at(k + 2) == 'l' || at(k + 2) == 'i') && k + 3 < n

    private fun viewport(): Viewport {
        val start = i
        var tag: Tag? = null
        var inline = false
        if (isViewport(i)) {
            tag = tagOrNull(i + 1)
            inline = at() != '\n'
            if (at() == '\n') i++
        }
        if (isViewport(i)) return Viewport(tag, emptyList())
        val lines = ArrayList<Node>()
        do {
            val mark = i
            var sub = false
            while (at() != '\n' && i < n && !(isViewport(i) && i != start)) {
                when (at()) {
                    ';' -> { sub = true; break }
                    '%' -> skipTag()
                    '#' -> skipComment()
                    else -> i++
                }
            }
            i = mark
            if (sub) lines += sublines(false) else {
                while (at() == '#') skipComment()
                if (isViewport(i)) break
                lines += line(false)
            }
            if (at() == '\n') i++
            while (at() == '#') skipComment()
            if (isViewport(i)) break
        } while (i < n && !(isViewport(i) && i != start))
        return Viewport(tag, lines, inline)
    }

    private fun stopsInCond(c: Char) = c == ',' || c == ')' || c == '|' || c == '>'

    private fun line(cond: Boolean): Line {
        val start = i
        while (at() == '\t') i++
        val items = ArrayList<Node>()
        while (i < n && at() != '\n' && at() != ';' && !(cond && stopsInCond(at())) && !(isViewport(i) && i != start)) {
            val before = i
            when {
                at() == '%' && at(i + 1) == '?' -> items += conditional()
                at() == '%' && at(i + 1) !in ESCAPES -> tagOrNull(i + 1)?.let { items += it }
                at() == '#' -> skipComment()
                else -> items += text(cond)
            }
            if (i == before) i++
        }
        return Line(items)
    }

    private fun sublines(cond: Boolean): Alternator {
        val start = i
        while (at() == '\t') i++
        var count = 1
        val mark = i
        while (i < n && at() != '\n' && !(cond && stopsInCond(at())) && !(isViewport(i) && i != start)) {
            when (at()) {
                '#' -> skipComment()
                '%' -> skipTag()
                ';' -> { count++; i++ }
                else -> i++
            }
        }
        i = mark
        val lines = ArrayList<Line>()
        for (k in 0 until count) {
            lines += line(cond)
            skipSpace()
            if (k != count - 1) { if (at() == ';') i++ else break }
        }
        return Alternator(lines)
    }

    private fun text(cond: Boolean): Text {
        val b = StringBuilder()
        while (i < n && at() != '\n' && at() != ';' && at() != '#' && !(cond && stopsInCond(at()))) {
            if (at() == '%') {
                if (at(i + 1) in ESCAPES) i++ else break
            }
            b.append(at()); i++
        }
        return Text(b.toString())
    }

    private fun conditional(): Node {
        val t = tagOrNull(i + 2)
        if (t == null) { if (at() == '<') skipList('<', '>'); return Text("") }
        if (at() != '<') return t
        i++
        val mark = i
        var count = 1
        while (i < n && at() != '>') {
            when (at()) {
                '#' -> skipComment()
                '%' -> skipTag()
                '|' -> { count++; i++; if (at() == '\n') i++ }
                else -> i++
            }
        }
        i = mark
        val branches = ArrayList<Node>()
        for (k in 0 until count) {
            if (at() == '\n') i++
            branches += codeArg()
            skipSpace()
            if (at() == '|' || at() == '>') i++ else break
            if (s[i - 1] == '>') break
        }
        return Cond(t, branches)
    }

    private fun codeArg(): Node {
        var k = i
        while (k < n && s[k] != '\n' && s[k] != '|' && s[k] != ',' && s[k] != '>' && s[k] != ')') {
            if (s[k] == ';') return sublines(true)
            if (s[k] == '%') { val save = i; i = k; skipTag(); k = i; i = save } else k++
        }
        return line(true)
    }

    private fun skipSpace() { while (at() == ' ' || at() == '\t') i++ }

    private fun skipComment() {
        while (i < n && at() != '\n') i++
        if (at() == '\n') i++
    }

    private fun skipList(open: Char, close: Char) {
        if (at() == open) i++
        while (i < n && at() != close) {
            when (at()) {
                '%' -> skipTag()
                '#' -> skipComment()
                else -> i++
            }
        }
        if (at() == close) i++
    }

    private fun skipTag() {
        if (at() == '%') i++
        val q = at() == '?'
        if (q) i++
        if (!q && at() in ESCAPES && i < n) i++
        else findTag(s, i)?.let { i += it.name.length }
        if (at() == '(') skipList('(', ')')
        if (at() == '<') skipList('<', '>')
    }

    /** An unknown tag is skipped with its arguments instead of failing the whole theme. */
    private fun tagOrNull(nameAt: Int): Tag? {
        val info = findTag(s, nameAt)
        if (info == null) {
            i = nameAt
            var k = 0
            while (k < 2 && at().isLetter()) { i++; k++ }
            if (at() == '(') skipList('(', ')')
            return null
        }
        return try { tag(nameAt) } catch (e: SkinParseException) {
            i = nameAt + info.name.length
            if (at() == '(') skipList('(', ')')
            null
        }
    }

    private fun scanInt(): Int {
        var v = 0; var sign = 1; var any = false
        while (true) {
            when {
                at() == '#' -> { skipComment(); if (any) break }
                at() == '-' && !any -> { sign = -1; i++ }
                at().isDigit() -> { v = v * 10 + (at() - '0'); any = true; i++ }
                else -> break
            }
        }
        return sign * v
    }

    private fun scanString(): String {
        val b = StringBuilder()
        while (i < n && at() != ',' && at() != ')') {
            if (at() == '#') { skipComment(); continue }
            if (at() == '%') i++
            if (at() == '\n') throw SkinParseException("newline in string")
            b.append(at()); i++
        }
        return b.toString()
    }

    /** Parses the tag whose name starts at [nameAt]; leaves [i] after its arguments. */
    private fun tag(nameAt: Int): Tag {
        val info = findTag(s, nameAt) ?: throw SkinParseException("unknown tag at $nameAt")
        i = nameAt + info.name.length
        var spec = info.params
        val qmark = spec.startsWith("?")
        if (qmark) spec = spec.substring(1)
        if (spec.isEmpty() || (spec[0] == '|' && at() != '(') || (qmark && at() != '(')) return Tag(info, emptyList())
        if (at() != '(') {
            if (spec[0] != '|') throw SkinParseException("( expected after %${info.name}")
            return Tag(info, emptyList())
        }
        i++
        // count the arguments
        val mark = i
        var count = 1
        while (i < n && at() != '\n' && at() != ')') {
            when {
                at() == '%' && at(i + 1) != ',' -> skipTag()
                at() == '#' -> skipComment()
                at() == ',' -> { count++; i++ }
                else -> i++
            }
        }
        i = mark
        val params = ArrayList<Param>()
        var p = 0 // position in spec
        var openBracket = -1
        for (k in 0 until count) {
            if (p >= spec.length) throw SkinParseException("too many arguments for %${info.name}")
            if (spec[p] == '|') p++
            skipSpace()
            if (at() == '#') skipComment()
            val type: Char
            if (spec[p] == '[') {
                openBracket = p
                p++
                val choices = StringBuilder()
                var canDefault = false
                while (p < spec.length && spec[p] != ']') { if (spec[p].isLowerCase()) canDefault = true; choices.append(spec[p].lowercaseChar()); p++ }
                var j = i
                var hasPct = false; var number = true; var hasDec = false
                while (j < n && s[j] != ',' && s[j] != ')') {
                    hasPct = hasPct || s[j] == '%'; hasDec = hasDec || s[j] == '.'
                    number = number && (s[j].isDigit() || s[j] == '.' || s[j] == '-' || s[j] == '%')
                    j++
                }
                val lastPct = j > i && s[j - 1] == '%'
                type = when {
                    canDefault && at() == '-' && !at(i + 1).isDigit() -> 'i'
                    number && hasDec && 'd' in choices -> 'd'
                    number && lastPct && 'p' in choices -> 'p'
                    number && ('i' in choices || 'd' in choices) -> if ('i' in choices) 'i' else 'd'
                    hasPct && ('t' in choices || 'c' in choices) -> if ('t' in choices) 't' else 'c'
                    's' in choices -> 's'
                    else -> throw SkinParseException("bad argument for %${info.name}")
                }
            } else type = spec[p]
            if (at() == '-' && !at(i + 1).isDigit()) {
                params += PDefault; i++
            } else when (type.lowercaseChar()) {
                'i' -> {
                    if (!at().isDigit() && at() != '-') throw SkinParseException("number expected for %${info.name}")
                    params += PInt(scanInt())
                }
                'd', 'p' -> {
                    var v = 0; var point = false; var tenth = false
                    while (at().isDigit() || at() == '.') {
                        if (at() != '.') {
                            v = v * 10 + (at() - '0')
                            if (point) { tenth = true; i++; break }
                        } else point = true
                        i++
                    }
                    if (!tenth) v *= 10
                    if (type.lowercaseChar() == 'd') params += PDec(v) else { params += PPct(v); i++ }
                }
                's', 'f' -> params += PStr(scanString())
                'c' -> params += PCode(codeArg())
                't' -> { if (at() != '%') throw SkinParseException("tag expected in %${info.name}"); params += PCode(tag(i + 1)) }
                else -> throw SkinParseException("bad spec for %${info.name}")
            }
            skipSpace()
            if (k < count - 1 && at() != ',') throw SkinParseException(", expected in %${info.name}")
            if (k == count - 1 && at() != ')') throw SkinParseException(") expected in %${info.name}")
            i++
            if (p + 1 < spec.length && spec[p + 1] == '*') {
                if (k + 1 == count) p += 2
                else if (openBracket >= 0 && spec[p] == ']') { p = openBracket; openBracket = -1 }
            } else p++
            if (p < spec.length && spec[p] == '|') p++
        }
        return Tag(info, params)
    }
}
