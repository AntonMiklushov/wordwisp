package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

private const val OPENING_LIMIT = 40

fun main(args: Array<String>) {
    require(args.isEmpty()) { "Usage: :tools:run" }
    val project = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data").isDirectory }
    val assets = project.resolve("app/src/main/assets")
    // First: a refused spelling list must stop the run before buildWords writes anything.
    val (russian, yo) = buildRussianLexicon(project.resolve("design/russian/data"), project.resolve("tools/data"))
    val rows = buildWords(project.resolve("tools/data"), project.resolve("tools/build/generator"))
    buildAssets(assets, AssetBuilder.lexicon(rows))
    buildAssets(assets.resolve("ru"), russian, "Russian")
    buildAssets(assets.resolve("ru"), russian, "Russian ё", yo)
}

/** With [yo] the lexicon is already written: the ё spellings and their own certified roots go beside it. */
private fun buildAssets(assets: File, lexicon: ByteArray, language: String = "English", yo: ByteArray? = null) {
    println("$language generator")
    val builder = AssetBuilder(lexicon, yo)
    val jobs = Executors.newFixedThreadPool(minOf(8, Runtime.getRuntime().availableProcessors()))
    try {
        val certified = Tier.entries.map { tier ->
            val candidates = builder.roots(tier)
            val results = jobs.invokeAll(candidates.map { id -> Callable { builder.probe(tier, id) } })
            val fits = results.mapNotNull { it.get() }.sortedByDescending { it.coverage }
            val count = fits.size / 5 * 5
            check(count >= 5) { "$tier needs a certified root for each ramp phase" }
            val ordered = fits.take(count).sortedWith(compareBy(AssetBuilder.RootFit::effort, AssetBuilder.RootFit::id))
            val opening = ordered.filter { it.coverage == 1.0 }.take(OPENING_LIMIT)
            check(opening.size >= 10) { "$tier needs ten fully covered opening levels" }
            println("$tier: ${ordered.size}/${candidates.size} roots certified, ${opening.size} opening roots")
            opening to ordered
        }
        fun rootOrder(limit: Int) = certified.map { (opening, ordered) ->
            val first = opening.take(limit)
            (first + ordered.filterNot { it in first }).map { it.id }.toIntArray()
        }
        // Chaos words that pass the ordinary root certification; chaotic Endless takes some levels from them.
        val chaos = Tier.entries.map { tier ->
            val fits = builder.roots(tier, true).filter(builder::isChaos).mapNotNull { builder.probe(tier, it, true) }
            println("$tier: ${fits.size} chaos roots")
            fits.sortedWith(compareBy(AssetBuilder.RootFit::effort, AssetBuilder.RootFit::id)).map { it.id }.toIntArray()
        }
        val roots = AssetBuilder.certified(rootOrder(OPENING_LIMIT), certified.map { it.first.size }, chaos)
        val start = System.nanoTime()
        Engine(lexicon, roots, yo)
        println("Engine asset load: ${(System.nanoTime() - start) / 1_000_000} ms")

        assets.mkdirs()
        val files = if (yo == null) listOf("lexicon.bin" to lexicon, "certified.bin" to roots)
            else listOf("yo.bin" to yo, "yo-certified.bin" to roots)
        for ((name, bytes) in files) {
            assets.resolve(name).writeBytes(bytes)
            println("$name: ${bytes.size} bytes")
        }
    } finally {
        jobs.shutdownNow()
    }
}
