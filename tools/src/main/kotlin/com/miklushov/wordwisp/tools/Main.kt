package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.DailyAssetBuilder
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.Callable
import java.util.concurrent.Executors

private const val DAYS = 3_650

fun main(args: Array<String>) {
    val regenerate = args.toList() == listOf("--regenerate-dailies")
    require(args.isEmpty() || regenerate) { "Usage: :tools:run [--args=--regenerate-dailies]" }
    val project = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data").isDirectory }
    val assets = project.resolve("app/src/main/assets")
    val archive = assets.resolve("dailies.bin")
    val existing = archive.takeIf { !regenerate && it.exists() }?.readBytes()
    val dailies = DailyAssetBuilder(existing)
    val rows = buildWords(project.resolve("tools/data"), project.resolve("tools/build/generator"))
    val lexicon = AssetBuilder.lexicon(rows)
    val builder = AssetBuilder(lexicon)
    val jobs = Executors.newFixedThreadPool(minOf(8, Runtime.getRuntime().availableProcessors()))
    try {
        val certified = Tier.entries.map { tier ->
            val candidates = builder.roots(tier)
            val results = jobs.invokeAll(candidates.map { id -> Callable { builder.probe(tier, id) } })
            val fits = results.mapNotNull { it.get() }.sortedByDescending { it.coverage }
            val count = fits.size / 5 * 5
            check(count >= 5) { "$tier needs a certified root for each ramp phase" }
            val roots = fits.take(count).sortedWith(compareBy(AssetBuilder.RootFit::effort, AssetBuilder.RootFit::id))
                .map { it.id }.toIntArray()
            println("$tier: ${roots.size}/${candidates.size} roots certified")
            roots
        }
        val words = rows.associateBy { it.word }
        val missing = (DAYS - dailies.count).coerceAtLeast(0)
        // Resume from the original draw when the archive ends halfway through a pair.
        val firstDraw = if (missing == 0) dailies.count else dailies.count - dailies.count % 7 % 2
        val days = jobs.invokeAll((firstDraw until DAYS).filter { it % 7 % 2 == 0 }.map { day ->
            Callable { builder.dailyPair(day, certified) }
        }).flatMap { it.get() }.drop(dailies.count - firstDraw).take(missing)
        for ((index, level) in days.withIndex()) verifyDaily(dailies.count + index, level, words)
        val roots = AssetBuilder.certified(certified)
        val archiveBytes = dailies.append(days)
        val start = System.nanoTime()
        val engine = Engine(lexicon, roots, archiveBytes)
        println("Engine asset load: ${(System.nanoTime() - start) / 1_000_000} ms")
        for ((index, level) in days.withIndex()) {
            val day = dailies.count + index
            check(engine.daily(day) == level) { "Daily $day codec mismatch" }
        }

        assets.mkdirs()
        if (!archiveBytes.contentEquals(existing)) {
            val output = Files.createTempFile(assets.toPath(), "dailies-", ".tmp")
            try {
                Files.write(output, archiveBytes)
                Files.move(output, archive.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(output)
            }
        }
        for ((name, bytes) in listOf("lexicon.bin" to lexicon, "certified.bin" to roots)) {
            assets.resolve(name).writeBytes(bytes)
            println("$name: ${bytes.size} bytes")
        }
        println("dailies.bin: ${archiveBytes.size} bytes, ${dailies.count} days preserved, ${days.size} generated and verified")
    } finally {
        jobs.shutdownNow()
    }
}
