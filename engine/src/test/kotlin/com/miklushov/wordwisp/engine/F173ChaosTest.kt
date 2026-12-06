package com.miklushov.wordwisp.engine

import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

internal fun f173Method(owner: Class<*>, name: String, oldArity: Int) = owner.methods.singleOrNull {
    it.name.substringBefore('-') == name && it.parameterCount == oldArity + 1 &&
        it.parameterTypes.last() == Boolean::class.javaPrimitiveType
}

internal class F173Modes(private val engine: Engine, private val chaos: Boolean) {
    private fun <T> call(name: String, vararg args: Any, normal: () -> T): T {
        val method = f173Method(Engine::class.java, name, args.size)
        if (method == null) {
            assertFalse("Engine.$name lacks the chaotic parameter", chaos)
            return normal()
        }
        @Suppress("UNCHECKED_CAST")
        return method.invoke(engine, *args, chaos) as T
    }

    fun endless(tier: Tier, index: Int, salt: Long) =
        call("endless", tier, index, salt) { engine.endless(tier, index, salt) }
    fun custom(shape: Set<Cell>, seed: Int) =
        call("custom", shape, seed) { engine.custom(shape, seed) }
    fun start(seed: Long, tier: Tier) =
        call("bloomStart", seed, tier) { engine.bloomStart(seed, tier) }
    fun next(seed: Long, stage: BloomStage, tier: Tier) =
        call("bloomNext", seed, stage, tier) { engine.bloomNext(seed, stage, tier) }
}

class F173ChaosTest {
    private val languages = listOf("en", "ru")
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "tools/data/grid").isDirectory }
    private val data = File(root, "tools/data")
    private fun words(name: String) = File(data, "grid/$name.txt").readLines().filter(String::isNotBlank).toSet()
    private fun lex(language: String) = d1Asset(language, "lexicon.bin")
    private fun engine(language: String) = Engine(lex(language), d1Asset(language, "certified.bin"))
    private val forms by lazy { File(data, "inflections.tsv").readLines().map { it.substringBefore('\t') }.toSet() }
    private fun shapes() = File(root, "design/generator/final-proto/golden/custom.json").reader().use { reader ->
        JsonParser.parseReader(reader).asJsonArray.map { it.asJsonObject }.filter {
            it["shape"].asString in setOf("plus 5x5", "ring 5x4", "comb 7")
        }.map { fixture ->
            fixture["cells"].asJsonArray.map { it.asJsonArray.let { pair -> Cell(pair[0].asInt, pair[1].asInt) } }.toSet()
        }
    }

    @Test fun dataGuardsRejectEachMutation() {
        for (language in languages) {
            val chaos = words("chaos-$language")
            val crude = words("crude-$language")
            val never = words("never-$language")
            val required = if (language == "en") "slut" else "шлюха"
            fun subset(values: Set<String>, crudeList: Set<String>) =
                assertEquals("$language chaos outside crude", emptySet<String>(), values - crudeList)
            fun outsideNever(neverList: Set<String>) =
                assertEquals("$language chaos intersects never", emptySet<String>(), chaos intersect neverList)
            fun outsideForms(formList: Set<String>) =
                assertEquals("$language chaos intersects inflection forms", emptySet<String>(), chaos intersect formList)
            fun requiredEntry(values: Set<String>) = assertTrue("$language chaos must contain $required", required in values)
            subset(chaos, crude)
            outsideNever(never)
            outsideForms(forms)
            requiredEntry(chaos)
            listOf<() -> Unit>(
                { subset(chaos, crude - required) },
                { outsideNever(never + required) },
                { outsideForms(forms + required) },
                { requiredEntry(chaos - required) },
            ).forEach { mutation ->
                val failure = assertThrows(AssertionError::class.java, mutation)
                println("F173 guard mutation: ${failure.message}")
            }
        }
    }

    @Test fun onlyCuratedWordsBecomeEligible() {
        for (language in languages) {
            val lex = Lexicon(lex(language))
            val chaos = words("chaos-$language")
            for (tier in Tier.entries) {
                val rules = lex.rules(tier)
                val rulesForMode = f173Method(Lexicon::class.java, "rules", 1)
                val method = f173Method(Rules::class.java, "allows", 3)
                val builder = AssetBuilder(lex(language))
                val builderMethod = f173Method(AssetBuilder::class.java, "allows", 3)
                val rulesConstructor = Rules::class.java.declaredConstructors.singleOrNull {
                    it.parameterCount == Rules::class.java.declaredMethods.count { method ->
                        method.name.matches(Regex("component[0-9]+"))
                    } && it.parameterTypes.lastOrNull() == Boolean::class.javaPrimitiveType
                }
                val chaosProperty = Rules::class.java.methods.singleOrNull { it.name == "getChaotic" }
                val configured = if (rulesConstructor != null && chaosProperty != null) {
                    val args = rulesConstructor.parameterTypes.indices.map { i ->
                        val component = Rules::class.java.getDeclaredMethod("component${i + 1}")
                        if (i == rulesConstructor.parameterCount - 1) true else component.invoke(rules)
                    }
                    rulesConstructor.newInstance(*args.toTypedArray()) as Rules
                } else null
                assertTrue("No chaotic eligibility entry point on Rules or AssetBuilder",
                    method != null || builderMethod != null || rulesForMode != null || configured != null)
                val chaoticRules = (rulesForMode?.invoke(lex, tier, true) as? Rules) ?: configured

                assertEquals("$language chaos flag set", chaos,
                    lex.words.indices.filter { lex.has(it, 4) }.mapTo(mutableSetOf()) { lex.words[it] })
                // Expert can place three-letter glue, so short words have a floor of three.
                // No slot can exceed the wheel; common words still obey rank and SCOWL.
                val expected = chaos.filterTo(mutableSetOf()) { word ->
                    val id = lex.id(word)
                    word.length in 3..rules.wheel.last &&
                        lex.answerRank(id, rules.russianPrimary) in 1..rules.rank &&
                        (language == "ru" || lex.scowl[id] <= if (word.length == 3) 35 else rules.scowl)
                }
                val actual = lex.words.indices.filterTo(mutableSetOf()) { id ->
                    val word = lex.words[id]
                    if (word.length !in 3..rules.wheel.last) return@filterTo false
                    fun allows(on: Boolean): Boolean = when {
                        builderMethod != null -> builderMethod.invoke(builder, tier, word, false, on) as Boolean
                        (!lex.has(id, ANSWER) && !(on && lex.has(id, 4))) -> false
                        method != null -> method.invoke(rules, lex, id, rules.rank, on) as Boolean
                        else -> (if (on) checkNotNull(chaoticRules) else rules).allows(lex, id)
                    }
                    allows(true) && !allows(false)
                }.mapTo(mutableSetOf()) { lex.words[it] }
                println("F173 $language $tier eligibility ${expected.size}/${chaos.size} after wheel length, rank and SCOWL")
                assertEquals("$language $tier eligibility delta", expected, actual)
            }
        }
    }

    @Test fun endlessPlacesChaosWordsAndCertifiedRoots() {
        val certified = languages.associateWith { language ->
            val chaos = words("chaos-$language")
            val bytes = lex(language)
            val lex = Lexicon(bytes)
            val shipped = AssetBuilder(bytes)
            val promoted = AssetBuilder(promoteChaosRows(bytes, lex, chaos))
            val unavailable = chaos.count { lex.id(it) < 0 }
            Tier.entries.associateWith { tier ->
                val current = shipped.roots(tier).count { lex.words[it] in chaos && shipped.probe(tier, it) != null }
                val eligible = promoted.roots(tier).count { lex.words[it] in chaos && promoted.probe(tier, it) != null }
                println("F173 $language $tier certified chaos roots: current=$current, " +
                    "normal certification with curated rows enabled=$eligible ($unavailable entries absent from grid lexicon)")
                eligible
            }
        }
        for (language in languages) {
            val mode = F173Modes(engine(language), true)
            val chaos = words("chaos-$language")
            for (tier in Tier.entries) {
                val levels = (0..199).map { mode.endless(tier, it, 0) }
                report("$language $tier Endless", levels.flatMap { it.words.map(Placed::word) }, chaos)
                if (certified.getValue(language).getValue(tier) > 0) {
                    assertTrue("$language $tier Endless used no certified chaos root", levels.any { it.root in chaos })
                }
            }
        }
    }

    // Run ordinary certification with only the decency filter removed. Keep all
    // ranks, spelling-list sizes, rare flags and Russian bonus data byte-for-byte.
    private fun promoteChaosRows(bytes: ByteArray, lex: Lexicon, chaos: Set<String>): ByteArray =
        bytes.copyOf().also { projected ->
            var offset = 9 // WWLX/WWLR, two versions and the 24-bit row count.
            for (word in lex.words) {
                offset += 2 + projected[offset + 1] + 5 // prefix, suffix, letters, rank, SCOWL, flags
                if (word in chaos) projected[offset - 1] = (projected[offset - 1].toInt() or ANSWER).toByte()
            }
        }

    @Test fun bloomPlacesChaosWords() {
        for (language in languages) {
            val mode = F173Modes(engine(language), true)
            for (tier in Tier.entries) {
                val placed = buildList {
                    for (seed in 0L until 100L) {
                        var stage = mode.start(seed, tier)
                        repeat(20) { index ->
                            addAll(stage.added)
                            if (index < 19) stage = mode.next(seed, stage, tier)
                        }
                    }
                }
                report("$language $tier Bloom", placed, words("chaos-$language"))
            }
        }
    }

    @Test fun customPlacesChaosWords() {
        // Custom has no tier input. Shapes cover 6- and 8-letter wheels.
        for (language in languages) {
            val mode = F173Modes(engine(language), true)
            val placed = shapes().flatMap { shape ->
                (0 until 100).flatMap { seed ->
                    (mode.custom(shape, seed) as? CustomResult.Filled)?.level?.words.orEmpty().map(Placed::word)
                }
            }
            report("$language Custom", placed, words("chaos-$language"))
        }
    }

    private fun report(sample: String, placed: List<String>, chaos: Set<String>) {
        val count = placed.count { it in chaos }
        println("F173 $sample chaos=$count/${placed.size}")
        assertTrue("$sample placed no chaos words", count > 0)
    }

    @Test fun freshEnginesAgreeInBothSwitchStates() {
        for (language in languages) for (chaos in listOf(false, true)) {
            val a = F173Modes(engine(language), chaos)
            val b = F173Modes(engine(language), chaos)
            for (tier in Tier.entries) {
                assertEquals("$language $tier Endless chaos=$chaos", a.endless(tier, 19, 777), b.endless(tier, 19, 777))
                var left = a.start(19, tier)
                var right = b.start(19, tier)
                repeat(20) { index ->
                    assertEquals("$language $tier Bloom stage ${index + 1} chaos=$chaos", left, right)
                    if (index < 19) {
                        left = a.next(19, left, tier)
                        right = b.next(19, right, tier)
                    }
                }
            }
            for (shape in shapes()) assertEquals("$language Custom chaos=$chaos", a.custom(shape, 37), b.custom(shape, 37))
        }
    }

    @Test fun switchOffKeepsBaseBytes() {
        val expected = mapOf(
            "en" to "81dcb22e0db1ca46fd27bfb6f8f8d77f8164eb3e0082f38c43667cca8073ab98",
            "ru" to "4b436255b6895174d06f6471b3fd95ff1c0e598f93752fa3b6f02dfb9088b0e9",
        )
        for (language in languages) {
            val engine = engine(language)
            val mode = F173Modes(engine, false)
            val digest = MessageDigest.getInstance("SHA-256")
            fun add(value: Any) { digest.update("$value\n".toByteArray(Charsets.UTF_8)) }
            for (tier in Tier.entries) {
                for (index in listOf(0, 9, 63, 151)) {
                    add(mode.endless(tier, index, 777))
                    add(engine.daily(tier, index))
                }
                for (seed in listOf(0L, 19L, -19L)) {
                    var stage = mode.start(seed, tier)
                    repeat(20) { index ->
                        add(stage)
                        if (index < 19) stage = mode.next(seed, stage, tier)
                    }
                }
            }
            val encode = f173Method(ShareCode::class.java, "encode", 3)
            for (shape in shapes()) for (seed in listOf(0, 37, 7919)) {
                add(mode.custom(shape, seed))
                add(encode?.invoke(ShareCode, shape, seed, language, false) ?: ShareCode.encode(shape, seed, language))
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            println("F173 $language switch-off SHA-256=$actual")
            assertEquals("$language switch-off digest at 05d4722", expected.getValue(language), actual)
        }
    }
}
