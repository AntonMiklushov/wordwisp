package com.miklushov.wordwisp.engine

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import java.security.MessageDigest
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Rewrites the engine's regression pins from the shipped assets; skipped in normal runs.
 * After `:tools:run`: `WRITE_GOLDENS=1 sh ./gradlew --no-daemon :engine:test --tests '*WriteGoldens' --rerun`.
 * Inputs (indices, shapes, seeds) come from the existing files; vectors and sharecode are never written.
 */
class WriteGoldens {
    @Test fun write() {
        assumeTrue(System.getenv("WRITE_GOLDENS") == "1")
        pins("en", "design/generator/final-proto/golden", ::golden)
        pins("ru", "design/russian/proto/golden", ::russianGolden)
    }

    private fun pins(language: String, directory: String, read: (String) -> com.google.gson.JsonElement) {
        val dir = generateSequence(File(".").canonicalFile) { it.parentFile }.map { it.resolve(directory) }
            .first(File::isDirectory)
        fun save(name: String, value: Any) = dir.resolve("$name.json").writeText(Gson().toJson(value) + "\n")
        fun placed(words: List<Placed>) = words.map { listOf(it.word, it.r, it.c, it.dir) }
        fun cells(cells: Iterable<Cell>) = cells.map { listOf(it.r, it.c) }

        val engine = d1Engine(language)
        val lex = Lexicon(d1Asset(language, "lexicon.bin"))
        fun letters(id: Int) = "ABHGRM".filterIndexed { bit, _ -> lex.flags[id].toInt() and (1 shl bit) != 0 }
        val answers = lex.words.indices.filter { lex.has(it, ANSWER) }
        val digest = answers.map { "${lex.words[it]}\t${lex.rank[it]}\t${lex.scowl[it].toInt() and 255}\t${letters(it)}" }
            .sorted().joinToString("\n")
        save("lexicon", mapOf(
            "words" to lex.words.size, "answers" to answers.size,
            "answers_sha256" to MessageDigest.getInstance("SHA-256").digest(digest.toByteArray())
                .joinToString("") { "%02x".format(it) },
            "answers_sha256_input" to "sorted lines word TAB rank TAB scowl TAB flags, joined by LF, no final LF",
            "flag_combinations" to lex.words.indices.groupingBy(::letters).eachCount().toSortedMap(),
            "growable_keys_by_length" to lex.words.indices.filter { lex.has(it, GROWABLE) }
                .map { letterKey(lex.words[it]) }.toSet().groupingBy { it.length }.eachCount().toSortedMap(),
            "log_th" to read("lexicon").asJsonObject["log_th"],
        ))
        save("certified", readCertified(d1Asset(language, "certified.bin"), lex).mapIndexed { i, tier ->
            Tier.entries[i].name.lowercase() to tier.roots.map { lex.words[it] }
        }.toMap())
        save("endless", read("endless").asJsonArray.map { it.asJsonObject }.map { old ->
            val tier = old["tier"].asString
            val index = old["index"].asInt
            val level = engine.endless(Tier.valueOf(tier.uppercase()), index)
            val grid = OracleGrid(level.words, "$tier[$index]")
            mapOf("tier" to tier, "index" to index, "wheel" to level.wheel, "root" to level.root,
                "words" to placed(level.words), "reveal" to cells(level.reveal), "autoFound" to level.autoFound,
                "difficulty" to level.difficulty, "step" to level.step, "ops" to level.ops,
                "grid" to List(grid.height) { r -> CharArray(grid.width) { c -> grid.letters[Cell(r, c)] ?: '.' }.concatToString() })
        })
        save("custom", read("custom").asJsonArray.map { it.asJsonObject }.map { old ->
            val shape = old["cells"].cellList()
            val seed = old["seed"].asInt
            val codeLanguage = ShareCode.decode(old["result"].asJsonObject["code"].asString).language
            val result = JsonObject()
            fun put(name: String, value: Any) = result.add(name, Gson().toJsonTree(value))
            put("code", ShareCode.encode(shape.toSet(), seed, codeLanguage))
            when (val fill = engine.custom(shape.toSet(), seed)) {
                is CustomResult.Filled -> fill.level.let { level ->
                    put("ok", true); put("root", level.root); put("wheel_len", level.wheel.length)
                    put("strict", level.step == 0); put("ops", level.ops)
                    put("words", level.words.map { it.word })
                    put("slots", level.words.map { listOf(it.dir, cells(it.cells())) })
                }
                is CustomResult.NoFill -> { put("ok", false); put("region", cells(fill.region)) }
                is CustomResult.Invalid -> error("Invalid golden shape")
            }
            mapOf("shape" to old["shape"].asString, "seed" to seed, "cells" to cells(shape), "result" to result)
        })
        save("bloom", read("bloom").asJsonArray.map { it.asJsonObject }.map { run ->
            val seed = run["seed"].asString.toULong().toLong()
            var stage = engine.bloomStart(seed)
            val stages = List(run["stages"].asJsonArray.size()) { i ->
                if (i > 0) stage = engine.bloomNext(seed, stage)
                mapOf("stage" to stage.stage, "kind" to stage.kind.name.lowercase(), "wheel" to stage.wheel,
                    "words" to placed(stage.words), "added" to stage.added, "dissolved" to stage.dissolved,
                    "tabu" to stage.tabu, "used" to stage.used, "ops" to stage.ops, "tried" to stage.tried)
            }
            mapOf("seed" to run["seed"], "stages" to stages)
        })
    }
}
