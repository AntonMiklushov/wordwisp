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
private const val OPENING_LIMIT = 40

fun main(args: Array<String>) {
    val regenerate = args.toList() == listOf("--regenerate-dailies")
    val regenerateRussian = args.toList() == listOf("--regenerate-ru-dailies")
    require(args.isEmpty() || regenerate || regenerateRussian) {
        "Usage: :tools:run [--args=--regenerate-dailies | --args=--regenerate-ru-dailies]"
    }
    val project = generateSequence(File(".").canonicalFile) { it.parentFile }
        .first { it.resolve("tools/data").isDirectory }
    val assets = project.resolve("app/src/main/assets")
    val rows = buildWords(project.resolve("tools/data"), project.resolve("tools/build/generator"))
    val russian = buildRussianLexicon(project.resolve("design/russian/data"), project.resolve("tools/data"))
    buildAssets(assets, AssetBuilder.lexicon(rows), regenerate)
    buildAssets(assets.resolve("ru"), russian, regenerate || regenerateRussian, russian = true)
}

private fun buildAssets(assets: File, lexicon: ByteArray, regenerate: Boolean, russian: Boolean = false) {
    val archive = assets.resolve("dailies.bin")
    val existing = archive.takeIf { !regenerate && it.exists() }?.readBytes()
    val dailies = DailyAssetBuilder(existing, russian)
    println(if (russian) "Russian generator" else "English generator")
    val builder = AssetBuilder(lexicon)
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
        val previous = if (dailies.count < DAYS) dailies.wheels() else emptyList()
        val days = if (dailies.count >= DAYS) emptyList() else {
            // Keep the Daily schedule stable when an archive is rebuilt.
            val schedule = builder.dailySchedule(rootOrder(10), previous, DAYS)
            jobs.invokeAll((dailies.count until DAYS).filter { it == dailies.count || it % 7 % 2 == 0 }.map { day ->
                val index = day - dailies.count
                val second = if (day % 7 in listOf(0, 2, 4)) schedule.getOrNull(index + 1) else null
                Callable { builder.dailyPair(day, schedule[index], second) }
            }).flatMap { it.get() }
        }
        val last = HashMap<String, Int>()
        for ((day, wheel) in previous.withIndex()) last[letterKey(wheel)] = day
        for ((index, level) in days.withIndex()) {
            val day = dailies.count + index
            verifyDaily(day, level, builder)
            val seen = last.put(letterKey(level.wheel), day)
            check(seen == null || day - seen >= 60) { "Daily $day repeats wheel from day $seen" }
        }
        val roots = AssetBuilder.certified(rootOrder(OPENING_LIMIT), certified.map { it.first.size })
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
