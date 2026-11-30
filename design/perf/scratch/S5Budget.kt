package com.miklushov.wordwisp.engine
import org.junit.Test
class S5Budget { @Test fun budget() {
    val sb = StringBuilder()
    for (lang in listOf("en", "ru")) {
        val d = if (lang == "en") "" else "$lang/"
        val e = Engine(asset("${d}lexicon.bin"), asset("${d}certified.bin"), asset("${d}dailies.bin"))
        for (tier in Tier.entries) {
            S5Trace.log.clear()
            for (i in 10 until 210) e.endless(tier, i)
            val ok = S5Trace.log.filter { it[5] == 1 }
            val frac = ok.map { it[0].toDouble() / it[2] }.sorted()
            val rs = ok.map { it[3].toDouble() }.sorted()
            fun q(xs: List<Double>, p: Double) = xs[minOf(xs.lastIndex, (p * xs.size).toInt())]
            sb.append("[budget $lang $tier] searches=${S5Trace.log.size} ok=${ok.size} lastImprove/budget p50=%.2f p75=%.2f p90=%.2f p95=%.2f max=%.2f; lastRestart p50=%.0f p95=%.0f; restartsRun p50=%d; ".format(
                q(frac,.5), q(frac,.75), q(frac,.9), q(frac,.95), frac.last(), q(rs,.5), q(rs,.95), ok.map{it[4]}.sorted()[ok.size/2]))
            for (cut in listOf(0.25, 0.5, 0.75)) sb.append("improved-after-%.0f%%=%.1f%% ".format(cut*100, 100.0*frac.count { it > cut } / frac.size))
            sb.append("\n")
        }
    }
    java.io.File("/home/admin/toolchain/tmp/s5/budget.txt").writeText(sb.toString())
} }
