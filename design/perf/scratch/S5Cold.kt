package com.miklushov.wordwisp.engine
import org.junit.Test
class S5Cold { @Test fun cold() {
    val sb = StringBuilder("[cold ${System.getProperty("s5.tag")}]")
    fun <T> t(name: String, f: () -> T): T { val s = System.nanoTime(); val r = f(); sb.append(" $name=%.0f".format((System.nanoTime() - s) / 1e6)); return r }
    for (lang in listOf(System.getProperty("s5.lang") ?: "en")) {
        val d = if (lang == "en") "" else "$lang/"
        val bytes = t("read") { Triple(asset("${d}lexicon.bin"), asset("${d}certified.bin"), asset("${d}dailies.bin")) }
        val e = t("Engine") { Engine(bytes.first, bytes.second, bytes.third) }
        t("daily") { e.daily(0) }
        t("endlessE0") { e.endless(Tier.EASY, 0) }
        t("endlessE1") { e.endless(Tier.EASY, 1) }
        t("endlessE50") { e.endless(Tier.EASY, 50) }
        t("endlessX50") { e.endless(Tier.EXPERT, 50) }
        t("custom") { e.custom(setOf(Cell(0,2),Cell(1,2),Cell(2,0),Cell(2,1),Cell(2,2),Cell(2,3),Cell(2,4),Cell(3,2),Cell(4,2)), 1) }
        var st = t("bloomStart") { e.bloomStart(0) }
        t("bloomNext x9") { repeat(9) { st = e.bloomNext(0, st) } }
    }
    java.io.File("/home/admin/toolchain/tmp/s5/cold.txt").appendText(sb.append("\n").toString())
} }
