package com.example

import com.example.core.ai.ToolRegistry
import com.example.core.operator.AiCallingEngine
import com.example.core.operator.AudioEventClass
import com.example.core.operator.CallLanguage
import com.example.core.operator.CallPhase
import com.example.core.operator.EarsAudioIntelligence
import com.example.core.operator.EyesVisionAnalyzer
import com.example.core.operator.HandsActionBus
import com.example.core.operator.HandsSafetyPolicy
import com.example.core.operator.VideoEditIntelligence
import com.example.core.tools.WebsiteRiskLevel
import com.example.core.tools.WebsiteSafetyEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class MultimodalOperatorTest {

    @Test
    fun earsDetectsSilenceForZeroSignal() {
        val pcm = ShortArray(16_000 * 2) // 2s silence
        val report = EarsAudioIntelligence.analyzePcm16(pcm, 16_000)
        assertEquals(AudioEventClass.SILENCE, report.detectedClass)
        assertEquals(100, report.silencePercent)
        assertEquals("QUIET", report.qualityGrade)
    }

    @Test
    fun earsDetectsClippingForOverdrivenSignal() {
        val pcm = ShortArray(16_000) { idx -> if (idx % 2 == 0) 32_700 else -32_700 }
        val report = EarsAudioIntelligence.analyzePcm16(pcm, 16_000)
        assertEquals(AudioEventClass.NOISE_OR_CLIP, report.detectedClass)
        assertEquals("CLIPPING", report.qualityGrade)
        assertTrue(report.clippingRatioPercent >= 50)
    }

    @Test
    fun earsDetectsRhythmicBeatsAndBpm() {
        val sampleRate = 16_000
        val durationSec = 4
        val pcm = ShortArray(sampleRate * durationSec)
        val beatIntervalSamples = sampleRate / 2 // 120 BPM (every 500ms)
        for (i in pcm.indices) {
            val posInBeat = i % beatIntervalSamples
            // 75ms percussive burst at each beat start, quiet floor between beats
            val amp = if (posInBeat < 1200) 18_000.0 else 350.0
            pcm[i] = (sin(2.0 * PI * 180.0 * i / sampleRate) * amp).roundToInt().toShort()
        }
        val report = EarsAudioIntelligence.analyzePcm16(pcm, sampleRate)
        assertTrue("Expected beat detections >= 3, got ${report.beatTimestampsMs.size}", report.beatTimestampsMs.size >= 3)
        assertTrue("Expected BPM near 120, got ${report.estimatedBpm}", report.estimatedBpm in 100..140)
        assertEquals(AudioEventClass.MUSIC_OR_BEAT, report.detectedClass)
    }

    @Test
    fun eyesDetectsSensitiveKeywordsAndAllowsBenignPrompts() {
        assertNotNull(EyesVisionAnalyzer.detectSensitiveKeywords("Please read my UPI PIN on screen"))
        assertNotNull(EyesVisionAnalyzer.detectSensitiveKeywords("Here is the OTP dialog"))
        assertNull(EyesVisionAnalyzer.detectSensitiveKeywords("Explain the video editing timeline tracks"))
    }

    @Test
    fun handsSafetyPolicyBlocksBankingAndSensitiveTargets() {
        assertTrue(HandsSafetyPolicy.isBlockedPackage("com.phonepe.app"))
        assertTrue(HandsSafetyPolicy.isBlockedPackage("com.example.mybank.app"))
        assertFalse(HandsSafetyPolicy.isBlockedPackage("com.android.chrome"))
        assertTrue(HandsSafetyPolicy.isSensitiveAction("Confirm Payment"))
        assertTrue(HandsSafetyPolicy.isSensitiveAction("Enter OTP"))
        assertFalse(HandsSafetyPolicy.isSensitiveAction("Next"))
    }

    @Test
    fun handsEmergencyStopAndApprovalGateBlockActions() {
        HandsActionBus.resumeAfterEmergencyStop()
        val unapproved = HandsActionBus.executeClickByText("Save", approved = false)
        assertTrue(unapproved.isFailure)
        assertTrue(unapproved.exceptionOrNull()?.message.orEmpty().contains("approval", ignoreCase = true))

        HandsActionBus.emergencyStop()
        assertTrue(HandsActionBus.state.value.emergencyStopped)
        val blockedByKillSwitch = HandsActionBus.executeClickByText("Save", approved = true)
        assertTrue(blockedByKillSwitch.isFailure)
        assertTrue(blockedByKillSwitch.exceptionOrNull()?.message.orEmpty().contains("Emergency Stop", ignoreCase = true))
        HandsActionBus.resumeAfterEmergencyStop()
    }

    @Test
    fun videoEditIntelligenceBuildsBeatAlignedAndFallbackPlans() {
        val sampleRate = 16_000
        val pcm = ShortArray(sampleRate * 4)
        for (i in pcm.indices) {
            val pos = i % (sampleRate / 2)
            val amp = if (pos < 1200) 18_000.0 else 300.0
            pcm[i] = (sin(2.0 * PI * 200.0 * i / sampleRate) * amp).roundToInt().toShort()
        }
        val beatReport = EarsAudioIntelligence.analyzePcm16(pcm, sampleRate)
        val plan = VideoEditIntelligence.buildBeatSyncPlan(beatReport, "2 video tracks + audio track", targetClipCount = 4)
        assertTrue(plan.requiresApproval)
        assertTrue(plan.cuts.isNotEmpty())
        assertTrue(plan.timelineSummary.contains("2 video tracks"))

        val silentReport = EarsAudioIntelligence.analyzePcm16(ShortArray(sampleRate * 3), sampleRate)
        val fallbackPlan = VideoEditIntelligence.buildBeatSyncPlan(silentReport, "", targetClipCount = 3)
        assertEquals(3, fallbackPlan.cuts.size)
        assertTrue(fallbackPlan.soundNotes.contains("Normalize", ignoreCase = true))
    }

    @Test
    fun websiteSafetyEngineEvaluatesSafeBlockedAndSuspiciousUrls() {
        val safe = WebsiteSafetyEngine.evaluate("https://developer.android.com/jetpack")
        assertEquals(WebsiteRiskLevel.SAFE, safe.level)
        assertEquals(0, safe.score)

        val blocked = WebsiteSafetyEngine.evaluate(
            "https://sub.badsite.example/login",
            blockedDomains = setOf("badsite.example")
        )
        assertEquals(WebsiteRiskLevel.BLOCKED, blocked.level)
        assertEquals(100, blocked.score)

        val puny = WebsiteSafetyEngine.evaluate("https://xn--pple-43d.com/verify-account")
        assertEquals(WebsiteRiskLevel.BLOCKED, puny.level)
        assertTrue(puny.reasons.any { it.contains("Punycode", ignoreCase = true) })

        val insecure = WebsiteSafetyEngine.evaluate("http://example.org/info")
        assertEquals(WebsiteRiskLevel.WARNING, insecure.level)
    }

    @Test
    fun toolRegistryDiscoversMultimodalOperatorToolsForEnglishAndHinglish() {
        val registry = ToolRegistry()
        val eyes = registry.discoverTools("mera screen dekho aur error batao")
        assertTrue(eyes.any { it.id == "eyes_analyze_screen" })

        val ears = registry.discoverTools("detect audio beat bpm and noise snr")
        assertTrue(ears.any { it.id == "ears_analyze_audio" })

        val hands = registry.discoverTools("button dabao via hands accessibility")
        assertTrue(hands.any { it.id == "hands_execute_action" })

        val safety = registry.discoverTools("check if this website url link is phishing scam")
        assertTrue(safety.any { it.id == "website_safety_check" })

        val video = registry.discoverTools("reel video edit beat sync cut banao")
        assertTrue(video.any { it.id == "video_beat_sync_plan" })

        val call = registry.discoverTools("start voice call hinglish baat")
        assertTrue(call.any { it.id == "ai_call_start" })
    }

    @Test
    fun aiCallingEngineTracksLifecycleAndHistoryFile() {
        val tmp = File.createTempFile("atlas_call_hist_test", ".json")
        try {
            val engine = AiCallingEngine(tmp)
            engine.startSession()
            assertEquals(CallPhase.LISTENING, engine.phase.value)
            engine.interruptForBargeIn()
            assertEquals(CallPhase.INTERRUPTED, engine.phase.value)
            val emptyEnd = engine.endSession(CallLanguage.HINGLISH, false)
            assertNull(emptyEnd)
            assertEquals(CallPhase.ENDED, engine.phase.value)
        } finally {
            tmp.delete()
        }
    }
}
