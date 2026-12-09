package com.miklushov.wordwisp.ui

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import org.junit.Test

class ClickSoundExportTest {
    @Test fun exportWavs() {
        val synthesize = Class.forName("com.miklushov.wordwisp.ui.FeedbackKt")
            .getDeclaredMethod("synthesize", Beat::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val directory = File("build/outputs/sounds").apply { mkdirs() }
        val format = AudioFormat(48_000f, 16, 1, true, false)
        for (beat in Beat.entries) {
            val variants = if (beat in listOf(Beat.Select, Beat.Back, Beat.Shuffle)) 8 else 1
            for (index in 0 until variants) {
                val pcm = synthesize.invoke(null, beat, index) as ShortArray
                val bytes = ByteBuffer.allocate(pcm.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(pcm)
                val name = beat.name.lowercase() + if (variants > 1) "-${index + 1}" else ""
                AudioInputStream(bytes.array().inputStream(), format, pcm.size.toLong()).use {
                    AudioSystem.write(it, AudioFileFormat.Type.WAVE, File(directory, "$name.wav"))
                }
            }
        }
    }
}
