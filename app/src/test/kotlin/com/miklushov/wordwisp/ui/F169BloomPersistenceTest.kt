package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.BloomScore
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.gameLanguage
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@OptIn(ExperimentalTestApi::class)
class F169BloomPersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val wall = 1796241600000L
    private val stamp = Stamp(wall, 100, null)

    // Bind the D2 arguments once available. At base, all tier requests use the
    // same real storage and generator so that the assertions see the old behavior.
    private val tieredScores = ProgressStore::class.java.methods.singleOrNull {
        it.name == "bloomScores" && it.parameterTypes.contentEquals(arrayOf(Tier::class.java))
    }
    private fun scores(store: ProgressStore, tier: Tier): List<BloomScore> {
        @Suppress("UNCHECKED_CAST")
        return (tieredScores?.invoke(store, tier) as? List<BloomScore>) ?: store.bloomScores()
    }

    private val tierGetter = BloomRun::class.java.methods.singleOrNull {
        it.name == "getTier" && it.parameterCount == 0 && it.returnType == Tier::class.java
    }
    private fun tier(run: BloomRun?) = run?.let { tierGetter?.invoke(it) as? Tier }

    private fun fresh(engine: Engine, seed: Long, tier: Tier): BloomRun {
        val method = BloomRun.Companion::class.java.methods.singleOrNull {
            it.name == "start" && it.parameterCount == 4 && Tier::class.java in it.parameterTypes
        } ?: return BloomRun.start(engine, seed, wall)
        val times = listOf(seed, wall).iterator()
        val args = method.parameterTypes.map {
            when (it) {
                Engine::class.java -> engine
                Tier::class.java -> tier
                else -> times.next()
            }
        }
        return method.invoke(BloomRun.Companion, *args.toTypedArray()) as BloomRun
    }

    @Test fun topTenBestAndRenderedResultBelongToTheRequestedTier() = f101Window { prefs ->
        val store = ProgressStore(prefs)
        val engine = context.assets.readEngine("en")
        val errors = mutableListOf<String>()
        val groups = linkedMapOf(Tier.EASY to (2001..2012), Tier.HARD to (1001..1012))
        for ((tier, values) in groups) for (score in values) {
            val run = fresh(engine, score.toLong(), tier).copy(ended = wall, hp = 0.0, score = score)
            val saved = runBlocking { checkNotNull(store.saveBloom(BloomSave(run, stamp), true, null)) }
            if (!saved.personalBest && score == values.first) errors += "$tier first score $score was not a personal best"
        }
        for ((tier, range) in groups) {
            val expected = range.reversed().take(10)
            val actual = scores(store, tier).map(BloomScore::score)
            if (actual != expected) errors += "$tier top ten expected $expected, got $actual"
        }
        for (tier in listOf(Tier.MEDIUM, Tier.EXPERT)) {
            val actual = scores(store, tier)
            if (actual.isNotEmpty()) errors += "$tier should have no best, got ${actual.first().score}"
        }

        f101App(prefs)
        for ((tier, expected) in listOf(Tier.EASY to "best 2012", Tier.HARD to "best 1012", Tier.EASY to "best 2012")) {
            f101SelectTier(tier)
            val labels = onAllNodes(hasTestTag("mode:bloom") or hasAnyAncestor(hasTestTag("mode:bloom")), useUnmergedTree = true)
                .fetchSemanticsNodes().flatMap(::f101Labels)
            if (expected !in labels) errors += "Home slider $tier expected '$expected', got $labels"
        }
        // The saved finished run is Hard while the slider is Easy.
        f101Tap("mode:bloom")
        await("bloom-result")
        val best = f101Labels(motionTag("best").fetchSemanticsNode())
        if ("Best 1012" !in best) errors += "Hard result with Easy selected expected 'Best 1012', got $best"
        val summary = motionTag("stats-chart:bloom").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val resultScores = Regex("""(\d+) ·""").findAll(summary).map { it.groupValues[1].toInt() }.toList()
        val expectedResult = (1003..1012).toSet()
        if (resultScores.size != 10 || resultScores.toSet() != expectedResult) {
            errors += "Hard result expected ten scores $expectedResult, got $resultScores ($summary)"
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun savedRunSurvivesSliderChangesRecreationAndParcelledRestoration() = runEmptyComposeUiTest {
        val prefs = context.getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        val bloom = context.bloomPreferences(prefs)
        check(bloom.edit().clear().commit())
        check(prefs.edit().clear().currentTestInstall().putString("game-language", "en")
            .putBoolean("tutorial-done", true).putBoolean("sound", false).putBoolean("haptics", false).commit())
        val errors = mutableListOf<String>()
        fun saved() = runBlocking { checkNotNull(ProgressStore(prefs, "en", bloom).bloom()) }.run
        fun expect(label: String, expected: Tier, seed: Long? = null) {
            val run = saved()
            if (tier(run) != expected) errors += "$label expected $expected, got ${tier(run) ?: "no tier"}"
            if (seed != null && run.seed != seed) errors += "$label changed run seed from $seed to ${run.seed}"
            val elapsed = 3000L
            val rate = (1.0 + 2.5 * kotlin.math.ln(run.stage.stage.toDouble())) / 300
            val factor = if (expected == Tier.HARD) 1.25 else 0.7
            val loss = run.hp - run.advance(run.at + elapsed).hp
            val target = rate * elapsed / 1000 * factor
            if (kotlin.math.abs(loss - target) > 1e-10)
                errors += "$label drain expected ${factor}×, got ${loss / (rate * elapsed / 1000)}×"
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            await("home-screen")
            f101SelectTier(Tier.HARD)
            f101Tap("mode:bloom")
            await("wheel")
            val seed = saved().seed
            expect("new run with Hard selected", Tier.HARD)
            f101Tap("game-menu")
            await("menu-home")
            f101Tap("menu-home")
            await("home-screen")
            f101SelectTier(Tier.EASY)
            f101Tap("mode:bloom")
            await("wheel")
            expect("reopened Hard run with Easy selected", Tier.HARD, seed)
            scenario.recreate()
            await("wheel")
            expect("recreated Hard run with Easy selected", Tier.HARD, seed)
        }
        val beforeDeath = saved().seed
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup(currentSavedStateWithoutComposeRoute())
        val restored = controller.use {
            await("wheel")
            val bundle = Bundle()
            controller.pause().stop().saveInstanceState(bundle)
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(bundle)
                parcel.setDataPosition(0)
                checkNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
            } finally {
                parcel.recycle()
            }
        }
        Robolectric.buildActivity(MainActivity::class.java).setup(restored).use {
            await("wheel")
            expect("Hard run after parcelled restoration", Tier.HARD, beforeDeath)
            f101Tap("game-menu")
            await("menu-restart")
            f101Tap("menu-restart")
            waitUntil("a fresh run has been saved", 10_000) {
                runBlocking { ProgressStore(prefs, "en", bloom).bloom() }?.run?.seed?.let { it != beforeDeath } == true
            }
            expect("new run after restart with Easy selected", Tier.EASY)
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun bloomKeepsTheHintedLetterAfterReturningFromHome() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("mode:bloom")
        await("wheel")
        assertTrue("Bloom needs a hint before its persistence can be tested", motionTagExists("hint"))
        f101Tap("hint")
        val target = f101Cells().first { hasClickAction().matches(it) }.config[SemanticsProperties.TestTag]
        f101Tap(target)
        waitUntil("Bloom opens the selected letter before leaving", 10_000) {
            f101Letters()[target]?.isNotEmpty() == true
        }
        val revealed = f101Letters()
        f101Tap("game-menu")
        await("menu-home")
        f101Tap("menu-home")
        await("home-screen")
        f101Tap("mode:bloom")
        await("wheel")
        assertEquals("Returning to the same Bloom run must restore the hinted letter", revealed, f101Letters())
    }

    @Test fun legacyScoresAndLiveRunsLandOnlyInMediumInBothLanguages() {
        val fixture = JSONObject(checkNotNull(javaClass.getResourceAsStream("/d1/0.6.5-upgrade.json"))
            .bufferedReader().use { it.readText() }).getJSONObject("prefs")
        val errors = mutableListOf<String>()
        for (version in listOf("0.6.5", "d9317da")) for (language in listOf("en", "ru")) {
            val prefix = if (language == "en") "" else "ru:"
            val old = prefs("f169-old-$version-$language")
            val destination = prefs("f169-destination-$version-$language")
            check(destination.edit().clear().commit())
            val store = ProgressStore(old, language, destination)
            val raw = when {
                version == "d9317da" -> candidateRuns.getValue(language)
                language == "ru" -> fixture.getString("ru:bloom-run")
                else -> englishReleaseRun(fixture)
            }
            val oldScores = if (version == "0.6.5") fixture.getString("ru:bloom-top")
                else """[[375,"2026-12-02"],[250,"2026-12-01"]]"""
            check(old.edit().clear().commit())
            val source = if (version == "0.6.5") old else destination
            check(source.edit().putString("${prefix}bloom-run", raw).putString("${prefix}bloom-top", oldScores).commit())
            val label = "$version $language"
            assertEquals("$label infers the language from unversioned keys", language, old.gameLanguage(destination))
            val saved = runBlocking { store.bloom() }?.run
            val payload = JSONArray(raw)
            val seed = payload.getLong(0)
            val score = payload.getInt(6)
            if (saved?.seed != seed || saved.score != score || saved.ended != null) {
                errors += "$label lost live seed $seed or score $score, got $saved"
            }
            if (tier(saved) != Tier.MEDIUM) errors += "$label live run expected MEDIUM, got ${tier(saved) ?: "no tier"}"
            val rows = JSONArray(oldScores)
            val expected = (0 until rows.length()).map { rows.getJSONArray(it).let { row -> BloomScore(row.getInt(0), row.getString(1)) } }
            for (tier in Tier.entries) {
                val wanted = if (tier == Tier.MEDIUM) expected else emptyList()
                val actual = scores(store, tier)
                if (actual != wanted) errors += "$label $tier expected scores $wanted, got $actual"
            }
            assertEquals("$label scores still identify language after lazy copy", language, old.gameLanguage(destination))
            val engine = context.assets.readEngine(language)
            for (tier in listOf(Tier.MEDIUM, Tier.EASY)) {
                val lower = fresh(engine, 87, tier).copy(ended = wall, hp = 0.0, score = 125)
                val written = runBlocking { checkNotNull(store.saveBloom(BloomSave(lower, stamp), true, null)) }
                val personalBest = tier == Tier.EASY
                if (written.personalBest != personalBest)
                    errors += "$label $tier score 125 expected personalBest=$personalBest, got ${written.personalBest}"
            }
            assertEquals("$label tiered writes still identify language", language, old.gameLanguage(destination))

            // With only a newly recorded Easy score present, neither a run key nor
            // a legacy score key can mask a language-inference regression.
            check(old.edit().clear().commit())
            check(destination.edit().clear().commit())
            val easyOnly = ProgressStore(old, language, destination)
            val lower = fresh(engine, 88, Tier.EASY).copy(ended = wall, hp = 0.0, score = 125)
            runBlocking { checkNotNull(easyOnly.saveBloom(BloomSave(lower, stamp), true, null)) }
            easyOnly.clearBloom()
            assertEquals("$label Easy records alone identify language", language, old.gameLanguage(destination))

            // The cold-start copy path is distinct from the lazy copy that restores a live run.
            check(destination.edit().clear().commit())
            check(old.edit().clear().putString("${prefix}bloom-top", oldScores).commit())
            ProgressStore.closeSession(old, destination, language) { stamp }
            val afterClose = ProgressStore(old, language, destination)
            assertEquals("$label cold-start suffix copy keeps Medium scores", expected, scores(afterClose, Tier.MEDIUM))
            assertEquals("$label moved records still identify language", language, old.gameLanguage(destination))
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    private fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    // Untiered run payloads emitted by ProgressStore at d9317da after one grid trace.
    private val candidateRuns = mapOf(
        "en" to """[104,[1,"START","ailm",[["mail",0,0,0],["aim",-1,2,1]],["mail","aim"],[],["ailm"],["mail","aim"],11,1],1796241600000,1,0.10500000000000001,1796241600000,25,["mail"],[0],1,"mail",0.10500000000000001,null,1796241600000,100,[],null,false]""",
        "ru" to """[104,[1,"START","дело",[["дело",0,0,0],["лед",-1,1,1],["дол",-1,3,1]],["дело","лед","дол"],[],["дело"],["дело","лед","дол"],54,1],1796241600000,1,0.10500000000000001,1796241600000,25,["дело"],[0],1,"дело",0.10500000000000001,null,1796241600000,100,[],null,false]""",
    )

    private fun englishReleaseRun(fixture: JSONObject): String {
        // The repository's released fixture is Russian. Exercise the identical
        // v0.6.5 English wire format with an English board and unprefixed keys.
        val raw = JSONArray(fixture.getString("ru:bloom-run"))
        raw.put(1, JSONArray("""[1,"START","acst",[["cat",0,0,0],["sat",-1,1,1]],["cat","sat"],[],["acst"],["cat","sat"],11,1]"""))
        raw.put(7, JSONArray("""["cat"]"""))
        raw.put(10, "cat")
        return raw.toString()
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("visible $tag", 10_000) { motionTagExists(tag) }
}
