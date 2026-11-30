package com.miklushov.wordwisp.engine
import org.junit.Test
class S5BloomFit { @Test fun fit() {
    val e = shippedEngine()
    val rows = ArrayList<DoubleArray>()
    for (pass in 0..1) for (seed in 0L until 200) {
        var st = e.bloomStart(seed)
        for (s in 2..40) {
            val t = System.nanoTime(); st = e.bloomNext(seed, st); val ms = (System.nanoTime() - t) / 1e6
            if (pass == 1) rows += doubleArrayOf(ms, st.ops.toDouble(), st.tried.toDouble(), s.toDouble(), seed.toDouble())
        }
    }
    // least squares ms = a*tried + b*ops
    var stt = 0.0; var sto = 0.0; var soo = 0.0; var sty = 0.0; var soy = 0.0
    for (r in rows) { stt += r[2]*r[2]; sto += r[2]*r[1]; soo += r[1]*r[1]; sty += r[2]*r[0]; soy += r[1]*r[0] }
    val det = stt*soo - sto*sto; val a = (sty*soo - soy*sto)/det; val b = (stt*soy - sto*sty)/det
    val worst = rows.maxBy { it[1] }
    // replay worst
    val seed = worst[4].toLong(); val stage = worst[3].toInt()
    var prev = e.bloomStart(seed); repeat(stage - 2) { prev = e.bloomNext(seed, prev) }
    val reps = (1..15).map { val t = System.nanoTime(); val r = e.bloomNext(seed, prev); ((System.nanoTime() - t) / 1e6) to r }
    val sorted = reps.map { it.first }.sorted()
    val sb = StringBuilder()
    sb.append("[bloomfit en v1 200x40 warm] n=${rows.size} a=%.3f ms/tried b=%.1f ns/op; ops max=%.0f (seed %d stage %d tried %.0f) ms=%.2f\n".format(a, b*1e6, worst[1], seed, stage, worst[2], worst[0]))
    sb.append("[bloomfit replay worst] ops=${reps[0].second.ops} tried=${reps[0].second.tried} kind=${reps[0].second.kind} ms min=%.2f p50=%.2f\n".format(sorted[0], sorted[sorted.size/2]))
    for ((ops, tried) in listOf(30_010 to 1, 42_964 to 2, 400_482 to 68)) sb.append("[bloomfit model v2] ops=$ops tried=$tried -> %.1f ms desktop\n".format(a*tried + b*ops))
    java.io.File("/home/admin/toolchain/tmp/s5/bloomfit.txt").writeText(sb.toString())
} }
