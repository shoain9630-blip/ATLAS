package com.example

import com.example.core.ai.MediaStudioAiEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaStudioHelpersTest {

    @Test
    fun wrapPcmAsWavProducesValidRiffHeaderAndPayload() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        val wav = MediaStudioAiEngine.wrapPcmAsWav(pcm, sampleRateHz = 24000, channels = 1)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val riffSize = ByteBuffer.wrap(wav, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val sampleRate = ByteBuffer.wrap(wav, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val dataSize = ByteBuffer.wrap(wav, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(36 + pcm.size, riffSize)
        assertEquals(24000, sampleRate)
        assertEquals(pcm.size, dataSize)
    }

    @Test
    fun parseVideoCompositionJsonBuildsStoryboardPlan() {
        val raw = """
            {
              "title": "ATLAS Launch Teaser",
              "aspectRatio": "9:16",
              "styleNotes": "High-contrast obsidian and cyan glow.",
              "scenes": [
                {
                  "sceneNumber": 1,
                  "title": "Core Ignition",
                  "durationSeconds": 6,
                  "visualPrompt": "Dark glowing cyan core orb pulsing in obsidian space",
                  "cameraMove": "Slow dolly in",
                  "transition": "Whip pan",
                  "voiceover": "Meet ATLAS CORE.",
                  "audioCue": "Sub bass riser"
                },
                {
                  "sceneNumber": 2,
                  "title": "Council Active",
                  "durationSeconds": 9,
                  "visualPrompt": "Holographic glass nodes collaborating around central hub",
                  "cameraMove": "Orbital track",
                  "transition": "Fade",
                  "voiceover": "One brain. Unified intelligence.",
                  "audioCue": "Warm synth chord"
                }
              ]
            }
        """.trimIndent()

        val plan = MediaStudioAiEngine.parseVideoCompositionJson(raw, "gemini-4-hydrogen")
        assertEquals("ATLAS Launch Teaser", plan.title)
        assertEquals("9:16", plan.aspectRatio)
        assertEquals(15, plan.totalDurationSeconds)
        assertEquals(2, plan.scenes.size)
        assertEquals("Core Ignition", plan.scenes[0].title)
        assertTrue(plan.scenes[1].voiceover.contains("Unified intelligence"))
    }
}
