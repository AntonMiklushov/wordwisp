package com.miklushov.wordwisp.engine
import org.junit.Test
class S5Cold2 { @Test fun cold() {
    val lang = System.getProperty("s5.lang") ?: "en"; val mode = System.getProperty("s5.mode") ?: "engine"
    val sb = StringBuilder("[cold2 $lang $mode]")
    fun <T> t(name: String, f: () -> T): T { val s = System.nanoTime(); val r = f(); sb.append(" $name=%.0f".format((System.nanoTime() - s) / 1e6)); return r }
    val d = if (lang == "en") "" else "$lang/"
    val (lx, cr, dl) = t("read") { Triple(asset("${d}lexicon.bin"), asset("${d}certified.bin"), asset("${d}dailies.bin")) }
    when (mode) {
        "split" -> {
            val lex = t("Lexicon") { Lexicon(lx) }
            t("certified") { readCertified(cr, lex) }
            t("dailyArchive") { DailyArchive(dl, lex.alphabet) }
            t("Engine2nd") { Engine(lx, cr, dl) }
        }
        "engine" -> {
            val e = t("Engine") { Engine(lx, cr, dl) }
            t("daily") { e.daily(0) }
            t("endlessE0") { e.endless(Tier.EASY, 0) }
            t("endlessM50") { e.endless(Tier.MEDIUM, 50) }
            t("endlessX50") { e.endless(Tier.EXPERT, 50) }
        }
        "bloom" -> { val seed = (System.getProperty("s5.seed") ?: "144").toLong()
            val e = t("Engine") { Engine(lx, cr, dl) }
            var st = t("start+3next") { var s = e.bloomStart(seed); repeat(3) { s = e.bloomNext(seed, s) }; s }
            val r = t("stage5") { e.bloomNext(seed, st) }
            sb.append(" ops=${r.ops} tried=${r.tried} kind=${r.kind}")
        }
    }
    java.io.File("/home/admin/toolchain/tmp/s5/cold2.txt").appendText(sb.append("\n").toString())
} }
