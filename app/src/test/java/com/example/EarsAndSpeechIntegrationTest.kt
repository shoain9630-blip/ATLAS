package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AtlasWakeWordService
import com.example.core.ai.ToolExecutionRequest
import com.example.core.ai.ToolExecutionResult
import com.example.core.ai.ToolRegistry
import com.example.core.ai.VoiceController
import com.example.core.ai.WakeWordMonitorBus
import com.example.core.ai.WakeWordPreferences
import com.example.core.operator.AudioEventClass
import com.example.core.operator.EarsAudioIntelligence
import com.example.core.operator.EarsWaveformBus
import com.example.core.operator.VideoEditIntelligence
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EarsAndSpeechIntegrationTest {

    @Before
    fun setUp() {
        EarsWaveformBus.reset()
        WakeWordMonitorBus.setStopped("IDLE", "reset")
    }

    @Test
    fun earsWaveformBusComputesPcmChunkMetricsAccurately() {
        val (emptyLevel, emptyDb, emptyClip) = EarsWaveformBus.computePcmChunkMetrics(ShortArray(0), 0)
        assertEquals(0f, emptyLevel, 0.001f)
        assertEquals(-60, emptyDb)
        assertFalse(emptyClip)

        val quiet = ShortArray(512)
        val (qLevel, qDb, qClip) = EarsWaveformBus.computePcmChunkMetrics(quiet, quiet.size)
        assertEquals(0f, qLevel, 0.001f)
        assertEquals(-60, qDb)
        assertFalse(qClip)

        val speechWave = ShortArray(1024) { i ->
            (sin(2.0 * PI * 320.0 * i / 16_000.0) * 9_000.0).roundToInt().toShort()
        }
        val (sLevel, sDb, sClip) = EarsWaveformBus.computePcmChunkMetrics(speechWave, speechWave.size)
        assertTrue("Expected non-zero visual amplitude, got $sLevel", sLevel > 0.3f)
        assertTrue("Expected realistic speech dB > -30, got $sDb", sDb > -30)
        assertFalse(sClip)

        val clipped = ShortArray(512) { idx -> if (idx % 2 == 0) 32_760 else -32_760 }
        val (_, cDb, cClip) = EarsWaveformBus.computePcmChunkMetrics(clipped, clipped.size)
        assertTrue("Expected clipping flag for overdriven PCM", cClip)
        assertTrue("Expected near-0dB peak, got $cDb", cDb >= -2)
    }

    @Test
    fun earsWaveformBusMaintainsRollingBufferPeakHoldAndIdleState() {
        repeat(EarsWaveformBus.MAX_BARS + 10) { idx ->
            val amp = if (idx == EarsWaveformBus.MAX_BARS) 0.92f else 0.25f
            val db = if (idx == EarsWaveformBus.MAX_BARS) -4 else -24
            EarsWaveformBus.pushSample(amp, db, sourceLabel = "LIVE MIC", isClipping = amp >= 0.9f)
        }
        val active = EarsWaveformBus.state.value
        assertEquals(EarsWaveformBus.MAX_BARS, active.samples.size)
        assertTrue(active.isActive)
        assertTrue("Peak dB should capture -4, got ${active.peakDb}", active.peakDb >= -4)
        assertEquals(0.25f, active.samples.last(), 0.01f)

        EarsWaveformBus.markIdle("CAPTURED", preservePeak = true)
        val idleKept = EarsWaveformBus.state.value
        assertFalse(idleKept.isActive)
        assertEquals("CAPTURED", idleKept.sourceLabel)
        assertEquals(-60, idleKept.currentDb)
        assertTrue(idleKept.peakDb >= -4)

        EarsWaveformBus.reset()
        val reset = EarsWaveformBus.state.value
        assertEquals(-60, reset.peakDb)
        assertEquals(0f, reset.peakLevel, 0.001f)
        assertTrue(reset.samples.all { it == 0f })
    }

    @Test
    fun earsAudioIntelligenceHandlesEmptySpeechAndRhythmEndToEnd() {
        val empty = EarsAudioIntelligence.analyzePcm16(ShortArray(0), 16_000)
        assertEquals("EMPTY", empty.qualityGrade)
        assertEquals(100, empty.silencePercent)
        assertEquals(AudioEventClass.SILENCE, empty.detectedClass)

        val sr = 16_000
        // Speech-like modulated 260 Hz signal with gentle pauses -> SPEECH
        val speechPcm = ShortArray(sr * 3) { i ->
            val envelope = if ((i / 4000) % 3 == 2) 0.12 else 1.0
            (sin(2.0 * PI * 260.0 * i / sr) * 8_000.0 * envelope).roundToInt().toShort()
        }
        val speechReport = EarsAudioIntelligence.analyzePcm16(speechPcm, sr)
        assertEquals(AudioEventClass.SPEECH, speechReport.detectedClass)
        assertTrue("Expected positive SNR, got ${speechReport.snrDb}", speechReport.snrDb >= 10)

        // 120 BPM pulsed audio -> MUSIC_OR_BEAT
        val beatPcm = ShortArray(sr * 4) { i ->
            val pos = i % (sr / 2)
            val amp = if (pos < 1200) 19_000.0 else 300.0
            (sin(2.0 * PI * 180.0 * i / sr) * amp).roundToInt().toShort()
        }
        val beatReport = EarsAudioIntelligence.analyzePcm16(beatPcm, sr)
        assertEquals(AudioEventClass.MUSIC_OR_BEAT, beatReport.detectedClass)
        assertTrue(beatReport.estimatedBpm in 100..140)
    }

    @Test
    fun voiceControllerNormalizesRmsAndFailsGracefullyWithoutSpeechService() {
        assertEquals(0f, VoiceController.normalizeSpeechRmsDb(-10f), 0.001f)
        assertEquals(0f, VoiceController.normalizeSpeechRmsDb(-2f), 0.001f)
        assertEquals(0.5f, VoiceController.normalizeSpeechRmsDb(4f), 0.001f)
        assertEquals(1f, VoiceController.normalizeSpeechRmsDb(10f), 0.001f)
        assertEquals(1f, VoiceController.normalizeSpeechRmsDb(25f), 0.001f)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = VoiceController(context)
        controller.setLanguage("hi-IN")

        var errorSeen: String? = null
        var ended = false
        controller.startListening(
            onResult = { /* not expected in headless JVM */ },
            onError = { errorSeen = it },
            onEnd = { ended = true },
            onRmsChanged = { rms ->
                val norm = VoiceController.normalizeSpeechRmsDb(rms)
                EarsWaveformBus.pushSample(norm, -20, sourceLabel = "SPEECH")
            }
        )

        if (!controller.isSpeechRecognitionAvailable()) {
            assertTrue("Expected graceful error callback when SpeechRecognizer unavailable", !errorSeen.isNullOrBlank())
            assertTrue("Expected onEnd callback after error", ended)
        }
        controller.stopListening()
        controller.stopSpeaking()
        controller.release()
    }

    @Test
    fun wakeWordServiceRejectsBackgroundStartWhenMicPermissionMissing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildService(AtlasWakeWordService::class.java).create()
        val service = controller.get()

        val startIntent = Intent(app, AtlasWakeWordService::class.java).apply {
            action = AtlasWakeWordService.ACTION_START
            putExtra(AtlasWakeWordService.EXTRA_SENSITIVITY, 0.7f)
            putExtra(AtlasWakeWordService.EXTRA_PHRASE, "Hey ATLAS")
        }
        service.onStartCommand(startIntent, 0, 1)
        assertEquals("PERMISSION_REQUIRED", WakeWordMonitorBus.state.value.statusLabel)
        assertFalse(WakeWordMonitorBus.state.value.isMonitoring)

        val stopIntent = Intent(app, AtlasWakeWordService::class.java).apply {
            action = AtlasWakeWordService.ACTION_STOP
        }
        service.onStartCommand(stopIntent, 0, 2)
        assertEquals("STOPPED", WakeWordMonitorBus.state.value.statusLabel)
        controller.destroy()
    }

    @Test
    fun wakeWordMatcherSupportsEnglishAndHinglishAndRationaleStringsExist() {
        assertTrue(WakeWordMonitorBus.matchesWakePhrase("Hey ATLAS open terminal", "Hey ATLAS"))
        assertTrue(WakeWordMonitorBus.matchesWakePhrase("atlas mera audio sunao", "Hey ATLAS"))
        assertFalse(WakeWordMonitorBus.matchesWakePhrase("hello weather today", "Hey ATLAS"))

        val highSens = WakeWordPreferences("Hey ATLAS", sensitivity = 0.95f)
        val lowSens = WakeWordPreferences("Hey ATLAS", sensitivity = 0.2f)
        assertTrue(highSens.triggerThreshold < lowSens.triggerThreshold)

        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.getString(R.string.mic_rationale_title_foreground).isNotBlank())
        assertTrue(context.getString(R.string.mic_rationale_title_background).isNotBlank())
        assertTrue(context.getString(R.string.mic_rationale_body_background).contains("notification", ignoreCase = true))
        assertTrue(context.getString(R.string.mic_rationale_denied_body).isNotBlank())
        assertTrue(context.getString(R.string.ears_waveform_content_desc).isNotBlank())
    }

    @Test
    fun toolRegistryIntegratesEarsAnalysisWithVideoBeatSyncPlan(): Unit = runBlocking {
        val sr = 16_000
        val beatPcm = ShortArray(sr * 4) { i ->
            val pos = i % (sr / 2)
            val amp = if (pos < 1200) 19_000.0 else 300.0
            (sin(2.0 * PI * 180.0 * i / sr) * amp).roundToInt().toShort()
        }
        val report = EarsAudioIntelligence.analyzePcm16(beatPcm, sr)
        val registry = ToolRegistry()
        registry.bindHandler("ears_analyze_audio") {
            Result.success("Class=${report.detectedClass.label}, BPM=${report.estimatedBpm}, Grade=${report.qualityGrade}")
        }
        registry.bindHandler("video_beat_sync_plan") { timeline ->
            val plan = VideoEditIntelligence.buildBeatSyncPlan(report, timeline, targetClipCount = 4)
            Result.success("Cuts=${plan.cuts.size}, BPM=${plan.bpm}, RequiresApproval=${plan.requiresApproval}")
        }

        val earsRes = registry.executeSafe(ToolExecutionRequest("ears_analyze_audio", "analyze mic beat"))
        assertTrue(earsRes is ToolExecutionResult.Success)
        assertTrue((earsRes as ToolExecutionResult.Success).output.contains("BPM="))

        val videoRes = registry.executeSafe(ToolExecutionRequest("video_beat_sync_plan", "2 video tracks"))
        assertTrue(videoRes is ToolExecutionResult.Success)
        assertTrue((videoRes as ToolExecutionResult.Success).output.contains("RequiresApproval=true"))
    }
}
