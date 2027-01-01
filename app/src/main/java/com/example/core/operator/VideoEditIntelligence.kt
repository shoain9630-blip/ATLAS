package com.example.core.operator

data class BeatCutRecommendation(
    val clipIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val transition: String,
    val reason: String
)

data class VideoEditPlan(
    val bpm: Int,
    val audioQuality: String,
    val detectedMode: String,
    val timelineSummary: String,
    val cuts: List<BeatCutRecommendation>,
    val soundNotes: String,
    val requiresApproval: Boolean = true
)

/**
 * Connects EARS (BPM, beat timestamps, SNR/noise), EYES (timeline description),
 * and HANDS (approval-gated execution) into a deterministic beat-sync edit plan.
 */
object VideoEditIntelligence {

    fun buildBeatSyncPlan(
        audio: AudioAnalysisReport,
        timelineContext: String,
        targetClipCount: Int = 6
    ): VideoEditPlan {
        val safeClips = targetClipCount.coerceIn(1, 16)
        val cuts = if (audio.beatTimestampsMs.size >= 2) {
            audio.beatTimestampsMs.take(safeClips + 1).zipWithNext().mapIndexed { idx, (start, end) ->
                val transition = when {
                    idx == 0 -> "Fade In + Crisp Cut"
                    audio.estimatedBpm >= 125 -> "Whip Cut / Zoom Punch"
                    idx % 2 == 0 -> "Match Cut"
                    else -> "Soft Cross-Dissolve"
                }
                BeatCutRecommendation(
                    clipIndex = idx + 1,
                    startMs = start,
                    endMs = end,
                    transition = transition,
                    reason = "Aligned to energy peak (${start}ms → ${end}ms)"
                )
            }
        } else {
            // Even fallback spacing based on measured duration when no beat spikes exist
            val durMs = (audio.durationSec * 1000.0).toLong().coerceAtLeast(3000L)
            val slice = (durMs / safeClips).coerceAtLeast(500L)
            (0 until safeClips).map { i ->
                BeatCutRecommendation(
                    clipIndex = i + 1,
                    startMs = i * slice,
                    endMs = (i + 1) * slice,
                    transition = if (audio.detectedClass == AudioEventClass.SPEECH) "J-Cut Dialogue Fade" else "Clean Cut",
                    reason = "No strong beat spike detected; spaced evenly across ${durMs / 1000}s clip."
                )
            }
        }

        val soundNotes = when (audio.qualityGrade) {
            "CLIPPING" -> "Apply -4 dB limiter & de-clipper before export (${audio.clippingRatioPercent}% clipped)."
            "NOISY" -> "Apply noise reduction gate around ${audio.noiseFloorDb} dB floor (SNR ${audio.snrDb} dB)."
            "QUIET" -> "Normalize dialogue to -14 LUFS; source RMS is ${audio.rmsDb} dB."
            else -> "Audio headroom looks healthy (${audio.rmsDb} dB RMS, ${audio.snrDb} dB SNR)."
        }

        return VideoEditPlan(
            bpm = audio.estimatedBpm,
            audioQuality = audio.qualityGrade,
            detectedMode = audio.detectedClass.label,
            timelineSummary = timelineContext.ifBlank { "No EYES timeline snapshot shared yet." },
            cuts = cuts,
            soundNotes = soundNotes,
            requiresApproval = true
        )
    }
}
