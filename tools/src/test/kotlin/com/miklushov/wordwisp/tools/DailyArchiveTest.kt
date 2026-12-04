package com.miklushov.wordwisp.tools

import com.miklushov.wordwisp.engine.AssetBuilder
import com.miklushov.wordwisp.engine.DailyAssetBuilder
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.DataInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyArchiveTest {
    @Test
    fun appendsWithoutChangingExistingRecordsOrUsingTheAppLexicon() {
        val first = level(Tier.MEDIUM, "cater")
        val second = level(Tier.MEDIUM, "stare")
        val third = level(Tier.MEDIUM, "traces")
        val initial = DailyAssetBuilder().append(listOf(first, second))
        val builder = DailyAssetBuilder(initial)
        assertEquals(2, builder.count)
        assertArrayEquals(initial, builder.append(emptyList()))
        val extended = builder.append(listOf(third))
        for (day in 0 until 2) assertArrayEquals(record(initial, day), record(extended, day))

        val words = listOf("grape", "planet", "section", "triangle")
        val lexicon = AssetBuilder.lexicon(words.map { AssetBuilder.Row(it, 1, 35, 3) })
        val certified = AssetBuilder.certified(words.indices.map { intArrayOf(it) })
        val engine = Engine(lexicon, certified, extended)
        assertEquals(listOf(first, second, third), (0..2).map(engine::daily))
        assertEquals(Trace.Grid(0), engine.classify(engine.daily(0), first.root, emptySet()))
    }

    @Test
    fun changingAnExportCannotChangeAPublishedDayInTheNextAppend() {
        val first = level(Tier.MEDIUM, "cater")
        val initial = DailyAssetBuilder().append(listOf(first))
        val published = record(initial, 0)
        val builder = DailyAssetBuilder(initial)
        val exported = builder.append(emptyList())
        val firstRecord = 8 + 3 * (builder.count + 1)
        exported[firstRecord + 3] = 16

        val extended = builder.append(listOf(level(Tier.MEDIUM, "stare")))
        assertArrayEquals("published day 0", published, record(extended, 0))
    }

    private fun level(tier: Tier, root: String) =
        Level(tier, root.reversed(), root, listOf(Placed(root, 0, 0, 0)), emptyList(), emptyList(), 1.25, 0, 17)

    private fun record(archive: ByteArray, day: Int): ByteArray = DataInputStream(archive.inputStream()).use { input ->
        input.skipBytes(6)
        val count = input.readUnsignedShort()
        val offsets = IntArray(count + 1) { (input.readUnsignedByte() shl 16) or input.readUnsignedShort() }
        val start = archive.size - input.available()
        archive.copyOfRange(start + offsets[day], start + offsets[day + 1])
    }
}
