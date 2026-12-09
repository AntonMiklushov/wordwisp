package com.miklushov.wordwisp.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class F25Test {
    private val bytes = asset("ru/lexicon.bin")
    private val lexicon = Lexicon(bytes)
    private val engine = Engine(bytes, asset("ru/certified.bin"))
    private val levels by lazy {
        Tier.entries.flatMap { tier -> List(20) { "$tier[${it + 1}]" to engine.endless(tier, it) } } +
            Tier.entries.flatMap { tier ->
                dailyPrefix("ru", tier, 21).mapIndexed { day, level -> "Daily $tier[${day + 1}]" to level }
            }
    }

    @Test fun sampledGridsUseCommonRussianNouns() {
        val marked = ("ама ага чело ост дева зало рада теза яга рута ант инк копа ленок барит вира вица пава рен кош " +
            "иуда амид кото сонм ирод ака хазарин власовец тонг зоря кус мара сортир сапр треба тора мета мсье " +
            "темь шпак арак шарап арап рема рапа хара рало путина эст купа корн").split(' ').toSet()
        val rare = gems("ru")
        val hits = levels.flatMap { (name, level) ->
            level.words.map { it.word }.filter { it in marked && !(level.tier >= Tier.HARD && it in rare) }.map { "$name $it (${engine.wordRank(it)})" }
        }
        assertTrue("Marked or obscure grid answers (${hits.size})\n${hits.joinToString("\n")}", hits.isEmpty())
    }

    @Test fun everydayNounsAreGridEligible() {
        val words = ("дом кот стол окно река соль лес сон нос рот хлеб вода дверь стул шкаф чашка ложка вилка тарелка " +
            "лампа книга ручка бумага школа мама папа брат сестра друг город улица машина автобус телефон " +
            "кафе ванная выходной руда флора бор").split(' ')
        assertEquals(40, words.size)
        assertEquals("Missing everyday answers", emptyList<String>(), words.filterNot { lexicon.has(lexicon.id(it), ANSWER) })
    }

    @Test fun previouslyAcceptedInnocentRootOverlapsAreListed() {
        val words = ("ссадина ссадины ссадил ссажен ссылка ссылкой ссылки ссылать ссуда ссуды ссудить ссужать " +
            "поссум поссума поссумы опоссум опоссумы скипидар педикюр педикюра педикюре педикюры хачапури " +
            "хохолок хохолка дауншифт себорея себореи себе саговник страхуй страхуем штрихуй штрихуя " +
            "психуй психует психуешь сплохуй ссунул ссасывай").split(' ')
        assertEquals(40, words.size)
        val verdicts = words.associateWith(::traceOnMatchingWheel)
        val accepted = releaseTraces("ru").intersect(words.toSet())
        assertTrue("Expected previously accepted innocent spellings", accepted.isNotEmpty())
        assertEquals("Previously accepted innocent spellings without a listing", emptyList<String>(),
            accepted.filter { verdicts[it] != Trace.Bonus })
    }

    @Test fun realNounsCanBeListedBonuses() {
        val words = listOf("хачапури", "дауншифт")
        assertEquals("Missing real spellings", emptyMap<String, Trace>(),
            words.associateWith(::traceOnMatchingWheel).filterValues { it != Trace.Bonus })
    }

    @Category(Slow::class) @Test fun vulgarKherIsAListedBonus() {
        val word = "хер"
        val level = Tier.entries.asSequence().flatMap { dailySurvey("ru", it).asSequence() }.first {
            canSpell(word, it.wheel) && it.words.none { answer -> answer.word == word }
        }
        val actual = engine.classify(level, word, emptySet())
        assertEquals("Daily ${level.tier} wheel ${level.wheel}: $word", Trace.Bonus, actual)
    }

    @Category(Slow::class) @Test fun vulgarKherIsNotGridEligible() {
        val word = "хер"
        val hit = Tier.entries.asSequence().flatMap { dailySurvey("ru", it).asSequence() }
            .firstOrNull { level -> level.words.any { it.word == word } }
        assertTrue("$word is grid-eligible; example $hit", !lexicon.has(lexicon.id(word), ANSWER) && hit == null)
    }

    private fun traceOnMatchingWheel(word: String): Trace {
        val level = Level(Tier.EXPERT, word, word, emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        return engine.classify(level, word, emptySet())
    }
}
