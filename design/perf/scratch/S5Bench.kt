package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.File
import org.junit.Test

// S5 scratch benchmark. Not part of the project.
class S5Bench {
    private val out = StringBuilder()
    private fun log(s: String) { println(s); out.appendLine(s) }
    private fun pct(xs: List<Double>): String {
        val s = xs.sorted()
        fun q(p: Double) = s[minOf(s.lastIndex, (p * s.size).toInt())]
        return "n=${s.size} p50=%.2f p95=%.2f max=%.2f mean=%.2f".format(q(0.5), q(0.95), s.last(), s.average())
    }
    private fun ipct(xs: List<Int>) = pct(xs.map { it.toDouble() })
    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1e6
    private fun heap(): Long { repeat(3) { System.gc(); Thread.sleep(50) }; val r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory() }

    private fun files(lang: String) = (if (lang == "en") "" else "$lang/").let { d ->
        Triple(asset("${d}lexicon.bin"), asset("${d}certified.bin"), asset("${d}dailies.bin"))
    }

    @Test fun all() {
        val which = System.getProperty("s5.which") ?: "load,endless,daily,classify,custom,bloom"
        for (lang in listOf("en", "ru")) {
            val (lx, cr, dl) = files(lang)
            if ("load" in which) load(lang, lx, cr, dl)
            val engine = Engine(lx, cr, dl)
            if ("endless" in which) endless(lang, engine)
            if ("daily" in which) daily(lang, engine)
            if ("classify" in which) classify(lang, engine, Lexicon(lx))
            if ("custom" in which) custom(lang, engine)
            if ("bloom" in which) bloom(lang, engine)
        }
        File(System.getProperty("s5.out") ?: "/home/admin/toolchain/tmp/s5/bench.txt").appendText(out.toString())
    }

    private fun load(lang: String, lx: ByteArray, cr: ByteArray, dl: ByteArray) {
        val h0 = heap()
        var t = System.nanoTime(); val lex = Lexicon(lx); val tLex = ms(t)
        t = System.nanoTime(); readCertified(cr, lex); val tCert = ms(t)
        t = System.nanoTime(); DailyArchive(dl, lex.alphabet); val tDaily = ms(t)
        val h1 = heap()
        log("[$lang load first-call] Lexicon=%.1f ms certified=%.1f ms daily=%.1f ms; words=${lex.words.size} answerKeys=${lex.byKey.size} heap+=%.1f MB".format(tLex, tCert, tDaily, (h1 - h0) / 1e6))
        t = System.nanoTime(); val bonusIdx = lex.spell("abc"); ms(t)
        t = System.nanoTime(); Bloom(lex); log("[$lang load] lazy Bloom(lex) first=%.1f ms".format(ms(t)))
        val warm = (1..8).map { val s = System.nanoTime(); Engine(lx, cr, dl); ms(s) }
        log("[$lang load warm Engine()] ${pct(warm)}")
        val lexWarm = (1..8).map { val s = System.nanoTime(); Lexicon(lx); ms(s) }
        log("[$lang load warm Lexicon()] ${pct(lexWarm)}")
        if (lang == "ru") {
            val input = readAsset(lx, "WWLR")
            // BonusForms alone: re-run by constructing the Lexicon is all we can do externally; measured via profile.
        }
        if (bonusIdx.isEmpty()) Unit
    }

    private fun endless(lang: String, engine: Engine) {
        val n = (System.getProperty("s5.n") ?: "200").toInt()
        for (tier in Tier.entries) {
            val times = ArrayList<Double>(); val ops = ArrayList<Int>()
            for (i in 0 until n) {
                val t = System.nanoTime(); val lv = engine.endless(tier, i); times += ms(t); ops += lv.ops
            }
            val nsPerOp = times.sum() * 1e6 / ops.sum()
            log("[$lang endless $tier] ms ${pct(times)} | ops ${ipct(ops)} | ns/op=%.0f".format(nsPerOp))
            val first = times.take(10)
            log("[$lang endless $tier] onboarding 0..9 ms ${pct(first)}")
        }
    }

    private fun daily(lang: String, engine: Engine) {
        val t = System.nanoTime(); engine.daily(0); val first = ms(t)
        val t2 = System.nanoTime(); for (d in 0 until 3650) engine.daily(d); val all = ms(t2)
        log("[$lang daily] first=%.2f ms, warm mean=%.1f us".format(first, all * 1000 / 3650))
    }

    private fun classify(lang: String, engine: Engine, lex: Lexicon) {
        val levels = (0 until 50).map { engine.endless(Tier.EXPERT, it) }
        val rng = Rng(7)
        val traces = levels.map { lv -> lv to List(400) { val w = rng.shuffle(lv.wheel); w.take(3 + rng.below(w.length - 2)) } }
        repeat(3) { for ((lv, ts) in traces) for (s in ts) engine.classify(lv, s, emptySet()) }
        val t = System.nanoTime(); var hits = 0
        for ((lv, ts) in traces) for (s in ts) if (engine.classify(lv, s, emptySet()) != Trace.None) hits++
        val per = ms(t) * 1e3 / (traces.size * 400)
        log("[$lang classify] warm mean=%.2f us/call (hits $hits of ${traces.size * 400})".format(per))
    }

    private fun custom(lang: String, engine: Engine) {
        val path = if (lang == "en") "design/generator/final-proto/golden/custom.json" else "design/russian/proto/golden/custom.json"
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }.first { it.resolve("AGENTS.md").isFile }
        val cases = JsonParser.parseString(root.resolve(path).readText()).asJsonArray
        val times = ArrayList<Double>(); val ops = ArrayList<Int>()
        for (c in cases) {
            val o = c.asJsonObject
            val cells = o["cells"].asJsonArray.map { p -> p.asJsonArray.let { Cell(it[0].asInt, it[1].asInt) } }.toSet()
            val seed = o["seed"].asInt
            val t = System.nanoTime(); val r = engine.custom(cells, seed); times += ms(t)
            if (r is CustomResult.Filled) ops += r.level.ops
            log("[$lang custom] ${o["shape"].asString} seed=$seed %.1f ms ${(r as? CustomResult.Filled)?.level?.ops ?: r::class.simpleName}".format(times.last()))
        }
        log("[$lang custom] ms ${pct(times)} | ops ${ipct(ops)}")
    }

    private fun bloom(lang: String, engine: Engine) {
        val seeds = (System.getProperty("s5.seeds") ?: "50").toLong()
        val stages = (System.getProperty("s5.stages") ?: "40").toInt()
        val byBand = linkedMapOf("1" to ArrayList<Pair<Double, Int>>(), "2-5" to ArrayList(), "6-15" to ArrayList(), "16+" to ArrayList())
        for (seed in 0L until seeds) {
            var prev: BloomStage? = null
            for (s in 1..stages) {
                val t = System.nanoTime()
                val st = if (prev == null) engine.bloomStart(seed) else engine.bloomNext(seed, prev)
                val dt = ms(t)
                val band = when { s == 1 -> "1"; s <= 5 -> "2-5"; s <= 15 -> "6-15"; else -> "16+" }
                byBand.getValue(band) += dt to st.ops
                prev = st
            }
        }
        val all = byBand.values.flatten()
        for ((band, xs) in byBand) log("[$lang bloom v1 stage $band] ms ${pct(xs.map { it.first })} | ops ${ipct(xs.map { it.second })}")
        log("[$lang bloom v1 all] ms ${pct(all.map { it.first })} | ops ${ipct(all.map { it.second })} | ns/op=%.0f".format(all.sumOf { it.first } * 1e6 / all.sumOf { it.second }))
        // Time vs ops regression for extrapolation to v2 ops.
        val big = all.filter { it.second > 5000 }
        if (big.isNotEmpty()) log("[$lang bloom v1 ops>5k] ns/op=%.0f (n=${big.size})".format(big.sumOf { it.first } * 1e6 / big.sumOf { it.second }))
    }
}
