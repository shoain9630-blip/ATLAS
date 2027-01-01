package com.example.core.operator

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class AudioEventClass(val label: String) {
    SILENCE("Silence"),
    SPEECH("Speech"),
    MUSIC_OR_BEAT("Music / Rhythm"),
    NOISE_OR_CLIP("Noise / Clipping")
}

data class AudioAnalysisReport(
    val sampleRateHz: Int,
    val durationSec: Double,
    val rmsDb: Int,
    val peakDb: Int,
    val noiseFloorDb: Int,
    val snrDb: Int,
    val clippingRatioPercent: Int,
    val silencePercent: Int,
    val detectedClass: AudioEventClass,
    val estimatedBpm: Int,
    val beatTimestampsMs: List<Long>,
    val qualityGrade: String,
    val notes: String
)

/**
 * Pure-Kotlin real DSP audio intelligence engine operating on PCM 16-bit samples
 * from Android AudioRecord (or imported audio buffers).
 * Provides RMS/peak/SNR quality scoring, silence/speech/music classification,
 * onset/beat detection, and BPM estimation for video beat-sync editing.
 */
object EarsAudioIntelligence {

    fun analyzePcm16(
        pcm: ShortArray,
        sampleRateHz: Int = 16_000,
        frameMs: Int = 50
    ): AudioAnalysisReport {
        if (pcm.isEmpty() || sampleRateHz <= 0) {
            return AudioAnalysisReport(
                sampleRateHz = sampleRateHz,
                durationSec = 0.0,
                rmsDb = -60,
                peakDb = -60,
                noiseFloorDb = -60,
                snrDb = 0,
                clippingRatioPercent = 0,
                silencePercent = 100,
                detectedClass = AudioEventClass.SILENCE,
                estimatedBpm = 0,
                beatTimestampsMs = emptyList(),
                qualityGrade = "EMPTY",
                notes = "No PCM audio samples captured."
            )
        }

        val frameSize = ((sampleRateHz * frameMs) / 1000).coerceAtLeast(64)
        var totalSq = 0.0
        var peakAbs = 0
        var clippedCount = 0

        for (s in pcm) {
            val a = abs(s.toInt())
            if (a > peakAbs) peakAbs = a
            if (a >= 32_000) clippedCount++
            val norm = s / 32768.0
            totalSq += norm * norm
        }

        val globalRms = sqrt(totalSq / pcm.size)
        val rmsDb = toDb(globalRms)
        val peakDb = toDb(peakAbs / 32768.0)
        val clipPct = ((clippedCount * 100L) / pcm.size).toInt().coerceIn(0, 100)

        // Frame-level energies for silence, noise floor, ZCR, and onset detection
        val frameEnergies = mutableListOf<Double>()
        val frameZcr = mutableListOf<Double>()
        var idx = 0
        while (idx + frameSize <= pcm.size) {
            var sq = 0.0
            var crossings = 0
            for (i in 0 until frameSize) {
                val cur = pcm[idx + i]
                val n = cur / 32768.0
                sq += n * n
                if (i > 0) {
                    val prev = pcm[idx + i - 1]
                    if ((prev >= 0 && cur < 0) || (prev < 0 && cur >= 0)) crossings++
                }
            }
            frameEnergies.add(sqrt(sq / frameSize))
            frameZcr.add(crossings.toDouble() / frameSize)
            idx += frameSize
        }

        if (frameEnergies.isEmpty()) {
            frameEnergies.add(globalRms)
            frameZcr.add(0.05)
        }

        val sortedEnergies = frameEnergies.sorted()
        val noiseFloorEnergy = sortedEnergies[(sortedEnergies.size * 0.15).toInt().coerceIn(0, sortedEnergies.lastIndex)]
        val noiseFloorDb = toDb(noiseFloorEnergy)
        val snrDb = (rmsDb - noiseFloorDb).coerceIn(0, 60)
        val silenceFrames = frameEnergies.count { it < 0.015 }
        val silencePct = ((silenceFrames * 100) / frameEnergies.size).coerceIn(0, 100)

        // Energy onset detection for beats (positive flux spikes above moving average)
        val beatTimesMs = mutableListOf<Long>()
        val avgEnergy = frameEnergies.average().coerceAtLeast(0.001)
        val onsetThreshold = avgEnergy * 1.45
        var lastBeatMs = -300L
        for (f in 1 until frameEnergies.size) {
            val flux = frameEnergies[f] - frameEnergies[f - 1]
            val tMs = f.toLong() * frameMs
            if (frameEnergies[f] >= onsetThreshold && flux > avgEnergy * 0.25 && (tMs - lastBeatMs) >= 240L) {
                beatTimesMs.add(tMs)
                lastBeatMs = tMs
            }
        }

        val estimatedBpm = if (beatTimesMs.size >= 2) {
            val intervals = beatTimesMs.zipWithNext { a, b -> b - a }.filter { it in 300L..1200L }
            if (intervals.isEmpty()) 0 else (60_000.0 / intervals.average()).roundToInt().coerceIn(50, 200)
        } else 0

        val avgZcr = frameZcr.average()
        val detectedClass = when {
            clipPct >= 5 -> AudioEventClass.NOISE_OR_CLIP
            silencePct >= 88 || rmsDb <= -45 -> AudioEventClass.SILENCE
            estimatedBpm in 65..185 && beatTimesMs.size >= 3 -> AudioEventClass.MUSIC_OR_BEAT
            avgZcr in 0.02..0.28 -> AudioEventClass.SPEECH
            else -> AudioEventClass.NOISE_OR_CLIP
        }

        val qualityGrade = when {
            clipPct >= 3 -> "CLIPPING"
            snrDb >= 20 && rmsDb > -35 -> "STUDIO"
            snrDb >= 12 -> "CLEAN"
            rmsDb <= -45 -> "QUIET"
            else -> "NOISY"
        }

        val notes = when (qualityGrade) {
            "CLIPPING" -> "Detected $clipPct% clipped samples; reduce mic gain."
            "NOISY" -> "Elevated noise floor ($noiseFloorDb dB, SNR $snrDb dB)."
            "STUDIO" -> "Clean capture with strong signal-to-noise ratio ($snrDb dB)."
            "QUIET" -> "Very quiet recording ($rmsDb dB); move closer to mic."
            else -> "Usable audio quality ($snrDb dB SNR)."
        }

        return AudioAnalysisReport(
            sampleRateHz = sampleRateHz,
            durationSec = pcm.size.toDouble() / sampleRateHz,
            rmsDb = rmsDb,
            peakDb = peakDb,
            noiseFloorDb = noiseFloorDb,
            snrDb = snrDb,
            clippingRatioPercent = clipPct,
            silencePercent = silencePct,
            detectedClass = detectedClass,
            estimatedBpm = estimatedBpm,
            beatTimestampsMs = beatTimesMs.take(64),
            qualityGrade = qualityGrade,
            notes = notes
        )
    }

    private fun toDb(linear: Double): Int =
        if (linear <= 0.0005) -60 else (20.0 * log10(linear)).roundToInt().coerceIn(-60, 0)
}

data class EarsLiveWaveState(
    val isActive: Boolean = false,
    val isClipping: Boolean = false,
    val sourceLabel: String = "STANDBY",
    val currentLevel: Float = 0f,
    val peakLevel: Float = 0f,
    val currentDb: Int = -60,
    val peakDb: Int = -60,
    val samples: List<Float> = List(EarsWaveformBus.MAX_BARS) { 0f }
)

/**
 * Real-time amplitude stream powering the EARS Jetpack Compose waveform visualizer.
 * Accepts chunks from both AudioRecord PCM capture and SpeechRecognizer.onRmsChanged.
 */
object EarsWaveformBus {
    const val MAX_BARS = 40

    private val _state = MutableStateFlow(EarsLiveWaveState())
    val state: StateFlow<EarsLiveWaveState> = _state.asStateFlow()

    fun computePcmChunkMetrics(pcm: ShortArray, count: Int): Triple<Float, Int, Boolean> {
        val safeCount = count.coerceIn(0, pcm.size)
        if (safeCount == 0) return Triple(0f, -60, false)
        var sumSq = 0.0
        var peakAbs = 0
        var clipped = 0
        for (i in 0 until safeCount) {
            val s = pcm[i]
            val a = abs(s.toInt())
            if (a > peakAbs) peakAbs = a
            if (a >= 32_000) clipped++
            val norm = s / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / safeCount)
        val db = if (rms <= 0.0005) -60 else (20.0 * log10(rms)).roundToInt().coerceIn(-60, 0)
        val visualLevel = (rms * 3.4).toFloat().coerceIn(0f, 1f)
        val isClipping = clipped > 0 && ((clipped * 100L) / safeCount) >= 1L
        return Triple(visualLevel, db, isClipping)
    }

    fun pushSample(
        level: Float,
        db: Int,
        sourceLabel: String = "LIVE MIC",
        isClipping: Boolean = false
    ) {
        val prev = _state.value
        val clamped = level.coerceIn(0f, 1f)
        val clampedDb = db.coerceIn(-60, 0)
        val nextSamples = (prev.samples.drop(1) + clamped).takeLast(MAX_BARS)
        val nextPeak = maxOf(prev.peakLevel * 0.96f, clamped)
        val nextPeakDb = if (clampedDb >= prev.peakDb || !prev.isActive) clampedDb else prev.peakDb
        _state.value = EarsLiveWaveState(
            isActive = true,
            isClipping = isClipping,
            sourceLabel = sourceLabel,
            currentLevel = clamped,
            peakLevel = nextPeak,
            currentDb = clampedDb,
            peakDb = nextPeakDb,
            samples = nextSamples
        )
    }

    fun markIdle(sourceLabel: String = "STANDBY", preservePeak: Boolean = true) {
        val prev = _state.value
        _state.value = EarsLiveWaveState(
            isActive = false,
            isClipping = false,
            sourceLabel = sourceLabel,
            currentLevel = 0f,
            peakLevel = if (preservePeak) prev.peakLevel else 0f,
            currentDb = -60,
            peakDb = if (preservePeak) prev.peakDb else -60,
            samples = if (preservePeak) prev.samples else List(MAX_BARS) { 0f }
        )
    }

    fun reset() {
        _state.value = EarsLiveWaveState()
    }
}

