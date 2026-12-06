package com.miklushov.wordwisp.engine

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class F173BonusGuardTest {
    @Test fun englishBonusBehaviorIsUnchanged() = verify("en", "eac8671ff25e93cccd6412720175a0f47c636fcb9c335aa4d61b2d3c283b727f")
    @Test fun russianBonusBehaviorIsUnchanged() = verify("ru", "6157955cdd2663bde4e44ec59ff5b802d02853683573c0a73a0828725c3b20ff")

    private fun verify(language: String, expectedDigest: String) {
        val words = requireNotNull(javaClass.getResourceAsStream("/f173/bonus-$language.txt"))
            .bufferedReader().use { it.readLines() }.filterNot { it.startsWith('#') }
        val prefix = if (language == "ru") "ru/" else ""
        val lexicon = asset("${prefix}lexicon.bin")
        val certified = asset("${prefix}certified.bin")
        val normal = Engine(lexicon, certified)
        val empty = Level(Tier.MEDIUM, "", "", emptyList(), emptyList(), emptyList(), 0.0, 0, 0)
        val endless = Engine::class.java.methods.singleOrNull {
            it.name == "endless" && it.parameterTypes.contentEquals(
                arrayOf(Tier::class.java, Int::class.javaPrimitiveType, Long::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType),
            )
        }
        val accepts = Engine::class.java.methods.singleOrNull {
            it.name == "accepts" && it.parameterTypes.contentEquals(
                arrayOf(String::class.java, Boolean::class.javaPrimitiveType),
            )
        }
        val classify = Engine::class.java.methods.singleOrNull {
            it.name == "classify" && it.parameterTypes.contentEquals(
                arrayOf(Level::class.java, String::class.java, Set::class.java, Boolean::class.javaPrimitiveType),
            )
        }
        val chaotic = if (endless != null || accepts != null || classify != null) Engine(lexicon, certified) else null
        // Keep the mode carried by the generated board while removing every grid word.
        val chaoticEmpty = (endless?.invoke(chaotic, Tier.MEDIUM, 19, 0L, true) as? Level)
            ?.copy(root = "", words = emptyList(), reveal = emptyList(), autoFound = emptyList()) ?: empty
        val digest = MessageDigest.getInstance("SHA-256")
        for (word in words) {
            val wheel = normal.normalize(word)
            val board = empty.copy(wheel = wheel)
            val found = emptySet<String>()
            val accepted = normal.accepts(word)
            val traced = normal.classify(board, word, found)
            digest.update("$word\t$accepted\t$traced\n".toByteArray(Charsets.UTF_8))
            if (chaotic != null) {
                val chaosBoard = chaoticEmpty.copy(wheel = wheel)
                val chaosAccepted = accepts?.invoke(chaotic, word, true) as? Boolean ?: chaotic.accepts(word)
                val chaosTrace = classify?.invoke(chaotic, chaosBoard, word, found, true) as? Trace
                    ?: chaotic.classify(chaosBoard, word, found)
                assertEquals("$language $word chaotic acceptance", accepted, chaosAccepted)
                assertEquals("$language $word chaotic trace", traced, chaosTrace)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        println("F173 $language ${words.size} words SHA-256=$actual chaos API exercised=${chaotic != null}")
        assertEquals("$language bonus behavior at 05d4722", expectedDigest, actual)
    }
}
