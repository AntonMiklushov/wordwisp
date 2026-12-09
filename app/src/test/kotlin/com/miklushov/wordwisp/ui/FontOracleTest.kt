package com.miklushov.wordwisp.ui

import java.io.File
import java.nio.ByteBuffer
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one pinned upstream (github.com/google/fonts, ofl/golostext/, Golos Text 2.005). See .omnigent/audit/font/PIN.md. */
internal object GolosPin {
    const val TITLE = "Golos Text variable font"
    const val COMMIT = "2441095a0a400b0e55902565efb75344ffe8cfca"
    const val URL = "https://github.com/google/fonts/tree/$COMMIT/ofl/golostext"
    const val SHA256 = "7beaf350d662e9304e61f0781d90ff340ed013c04b2e56607a160db444be2a4c" // GolosText[wght].ttf
    val ofl = checkNotNull(GolosPin::class.java.getResource("/GolosText-OFL-2441095.txt")).readText() // upstream OFL.txt at COMMIT
    val copyright = ofl.lines().first()
    /** Title, URL, then the upstream OFL.txt head (copyright and the three licence lines) up to its first rule. */
    val noticeEntry = listOf("# $TITLE", URL) + ofl.lines().takeWhile { !it.startsWith("---") }.map(String::trim).filter(String::isNotEmpty)
}

/** Golos Text replaces Lexend for every language (owner decision 2026-12-09). Run: sh ./gradlew :app:testFdroidDebugUnitTest --tests '*FontOracleTest*' */
class FontOracleTest {
    private val res = File("src/main/res")
    private val fontFile get() = checkNotNull(File(res, "font").listFiles()).single().also {
        assertEquals("exactly one bundled font file", 1, File(res, "font").listFiles()!!.size)
    }
    private val font get() = ByteBuffer.wrap(fontFile.readBytes())

    private fun table(tag: String): Int {
        val b = font
        for (i in 0 until b.getShort(4).toInt()) {
            val at = 12 + 16 * i
            if (String(ByteArray(4) { b.get(at + it) }, Charsets.ISO_8859_1) == tag) return b.getInt(at + 8)
        }
        error("font has no '$tag' table")
    }

    /** Code points mapped to a non-zero glyph by a Unicode cmap subtable (formats 4 and 12). */
    private fun mapped(cp: Int): Boolean {
        val b = font
        val cmap = table("cmap")
        for (i in 0 until b.getShort(cmap + 2).toInt()) {
            val plat = b.getShort(cmap + 4 + 8 * i).toInt(); val enc = b.getShort(cmap + 6 + 8 * i).toInt()
            if (!(plat == 0 || plat == 3 && (enc == 1 || enc == 10))) continue
            val sub = cmap + b.getInt(cmap + 8 + 8 * i)
            when (b.getShort(sub).toInt() and 0xFFFF) {
                4 -> {
                    if (cp > 0xFFFF) continue
                    val n = (b.getShort(sub + 6).toInt() and 0xFFFF) / 2
                    val end = sub + 14; val start = end + 2 * n + 2; val delta = start + 2 * n; val range = delta + 2 * n
                    for (s in 0 until n) {
                        if (cp > (b.getShort(end + 2 * s).toInt() and 0xFFFF)) continue
                        if (cp < (b.getShort(start + 2 * s).toInt() and 0xFFFF)) break
                        val ro = b.getShort(range + 2 * s).toInt() and 0xFFFF
                        val d = b.getShort(delta + 2 * s).toInt()
                        val g = if (ro == 0) cp + d else
                            (b.getShort(range + 2 * s + ro + 2 * (cp - (b.getShort(start + 2 * s).toInt() and 0xFFFF))).toInt() and 0xFFFF).let { if (it == 0) 0 else it + d }
                        if (g and 0xFFFF != 0) return true
                        break
                    }
                }
                12 -> for (g in 0 until b.getInt(sub + 12)) {
                    val at = sub + 16 + 12 * g
                    if (cp in b.getInt(at)..b.getInt(at + 4)) return true
                }
            }
        }
        return false
    }

    private fun stringChars(): Set<Int> {
        val spec = Regex("%(%|(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z])")
        val chars = sortedSetOf<Int>()
        for (dir in checkNotNull(res.listFiles { f -> f.name.startsWith("values") })) {
            val f = File(dir, "strings.xml").takeIf { it.exists() } ?: continue
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val nodes = doc.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val e = nodes.item(i)
                if (e.nodeName != "string" && e.nodeName != "item") continue
                var t = e.textContent.trim()
                if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) t = t.substring(1, t.length - 1)
                t = Regex("\\\\(u[0-9a-fA-F]{4}|.)").replace(t) { m ->
                    val s = m.groupValues[1]
                    if (s.length == 5) s.drop(1).toInt(16).toChar().toString() else if (s == "n" || s == "t") " " else s
                }
                t = spec.replace(t) { if (it.value == "%%") "%" else "" }
                t.codePoints().forEach { if (!Character.isWhitespace(it) && !Character.isISOControl(it)) chars += it }
            }
        }
        return chars
    }

    @Test fun fontCoversEveryCharacterTheAppShows() {
        val base = ('A'..'Z') + ('a'..'z') + ('А'..'Я') + ('а'..'я') + 'Ё' + 'ё' + ('0'..'9')
        // Director ruling: no candidate font has U+2726; it stays a pre-existing system fallback.
        val exempt = setOf(0x2726)
        val missing = (base.map { it.code } + stringChars()).toSortedSet().filter { it !in exempt && !mapped(it) }
        assertTrue("${fontFile.name} lacks ${missing.size} glyphs: " + missing.joinToString(" ") { "U+%04X(%s)".format(it, String(Character.toChars(it))) },
            missing.isEmpty())
    }

    @Test fun fontFamilyIsGolosText() {
        val b = font
        val name = table("name")
        val families = (0 until b.getShort(name + 2).toInt()).mapNotNull { i ->
            val at = name + 6 + 12 * i
            val plat = b.getShort(at).toInt(); val id = b.getShort(at + 6).toInt()
            if (id != 1 && id != 16) return@mapNotNull null
            val bytes = ByteArray(b.getShort(at + 8).toInt()) { b.get(name + (b.getShort(name + 4).toInt() and 0xFFFF) + (b.getShort(at + 10).toInt() and 0xFFFF) + it) }
            String(bytes, if (plat == 3 || plat == 0) Charsets.UTF_16BE else Charsets.ISO_8859_1)
        }
        assertTrue("name table family (IDs 1/16) must be 'Golos Text', was $families", "Golos Text" in families)
    }

    @Test fun licenceAndNoticeNameGolosText() {
        assertEquals("Golos Text Project Authors copyright, verbatim from upstream OFL.txt", "Copyright 2019 The Golos Text Project Authors (https://github.com/googlefonts/golos-text)", GolosPin.copyright)
        val texts = File("../LICENSES").listFiles()!!.filter { it.name.startsWith("OFL-1.1") }.associate { it.name to it.readText() }
        assertTrue("a LICENSES/OFL-1.1* file equal to upstream OFL.txt at ${GolosPin.COMMIT}; found ${texts.keys}", GolosPin.ofl in texts.values)
        val lines = File("src/main/assets/NOTICES.txt").readLines()
        assertEquals("NOTICES.txt font entry", GolosPin.noticeEntry, fontEntry(lines))
        assertTrue("NOTICES.txt must not mention Lexend", lines.none { "lexend" in it.lowercase() })
    }

    @Test fun bundledFontIsThePinnedUpstreamFile() {
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(fontFile.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("sha256 of ${fontFile.name}", GolosPin.SHA256, sha)
    }

    @Test fun noLexendLeftInAppSources() {
        val hits = File("src/main").walkTopDown().filter { it.isFile && !it.name.endsWith(".ttf") }
            .filter { "lexend" in it.path.lowercase() || "lexend" in it.readBytes().toString(Charsets.ISO_8859_1).lowercase() }
            .map { it.path }.toList() + File("../LICENSES").list()!!.filter { "lexend" in it.lowercase() }
        assertTrue("Lexend remains in: $hits", hits.isEmpty())
    }

    // Regression guard (green at base too: Lexend also has wght). Robolectric NATIVE text is not asserted: the axis is what the FontFamily weights 500/600 rely on.
    @Test fun fontHasWeightAxisCovering400To600() {
        val b = font
        val fvar = table("fvar")
        val axes = (0 until b.getShort(fvar + 8).toInt()).associate { i ->
            val at = fvar + (b.getShort(fvar + 4).toInt() and 0xFFFF) + (b.getShort(fvar + 10).toInt() and 0xFFFF) * i
            String(ByteArray(4) { b.get(at + it) }, Charsets.ISO_8859_1) to (b.getInt(at + 4) / 65536.0..b.getInt(at + 12) / 65536.0)
        }
        val wght = checkNotNull(axes["wght"]) { "no wght axis, axes=${axes.keys}" }
        assertTrue("wght axis $wght must cover 400..600", wght.start <= 400.0 && wght.endInclusive >= 600.0)
    }
}
