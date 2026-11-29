package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

private const val DAYS = 3_650

fun main() {
    val project = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data").isDirectory }
    val assets = project.resolve("app/src/main/assets")
    val rows = buildWords(project.resolve("tools/data"), project.resolve("tools/build/generator"))
    val lexicon = AssetBuilder.lexicon(rows)
    val builder = AssetBuilder(lexicon)
    val jobs = Executors.newFixedThreadPool(minOf(8, Runtime.getRuntime().availableProcessors()))
    try {
        val certified = Tier.entries.map { tier ->
            val candidates = builder.roots(tier)
            val results = jobs.invokeAll(candidates.map { id -> Callable { builder.certifies(tier, id) } })
            val roots = candidates.filterIndexed { i, _ -> results[i].get() }.toIntArray()
            println("$tier: ${roots.size}/${candidates.size} roots certified")
            roots
        }
        val words = rows.associateBy { it.word }
        val days = jobs.invokeAll((0 until DAYS).map { day ->
            Callable { builder.daily(day, certified).also { verifyDaily(day, it, words) } }
        }).map { it.get() }
        val roots = AssetBuilder.certified(certified)
        val dailies = builder.dailies(days)
        val start = System.nanoTime()
        val engine = Engine(lexicon, roots, dailies)
        println("Engine asset load: ${(System.nanoTime() - start) / 1_000_000} ms")
        for ((day, level) in days.withIndex()) check(engine.daily(day) == level) { "Daily $day codec mismatch" }

        assets.mkdirs()
        for ((name, bytes) in listOf("lexicon.bin" to lexicon, "certified.bin" to roots, "dailies.bin" to dailies)) {
            assets.resolve(name).writeBytes(bytes)
            println("$name: ${bytes.size} bytes")
        }
        println("$DAYS Daily levels verified")
    } finally {
        jobs.shutdownNow()
    }
}
