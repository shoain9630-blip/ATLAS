package com.example.core.ai

import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.core.model.DefaultCatalog
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = "MediaStudioAiEngine"
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val AUDIO_TIMEOUT_MS = 45_000L
private const val VIDEO_PLAN_TIMEOUT_MS = 35_000L

data class VideoScene(
    val sceneNumber: Int,
    val title: String,
    val durationSeconds: Int,
    val visualPrompt: String,
    val cameraMove: String,
    val transition: String,
    val voiceover: String,
    val audioCue: String,
    val keyframeBitmap: Bitmap? = null
)

data class VideoCompositionPlan(
    val title: String,
    val aspectRatio: String,
    val totalDurationSeconds: Int,
    val styleNotes: String,
    val scenes: List<VideoScene>,
    val modelUsed: String
)

data class GeneratedAudioAsset(
    val prompt: String,
    val scriptText: String,
    val pcmBytes: ByteArray?,
    val mimeType: String,
    val sampleRateHz: Int,
    val modelUsed: String,
    val fallbackNote: String? = null
)

/**
 * Multi-modal Media Studio Engine backed by Firebase AI Logic:
 * - Image generation & editing via Nano Banana 2.1 / Gemini 3 Pro Image / Flash-Lite Image
 * - Generative audio / voice synthesis via Gemini 3.1 Flash TTS preview (+ WAV export helper)
 * - Video composition storyboarding via Gemini 4 Hydrogen / 3.5 Flash-Lite structured JSON
 *   (no fake rendered video claims — genuine shot-by-shot scene graph + real keyframe rendering).
 */
class MediaStudioAiEngine {

    private fun imageModel(modelName: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName.takeIf {
                it == DefaultCatalog.MODEL_NANO_BANANA ||
                    it == DefaultCatalog.MODEL_PRO_IMAGE ||
                    it == DefaultCatalog.MODEL_FLASH_LITE_IMAGE
            } ?: DefaultCatalog.MODEL_NANO_BANANA,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )

    private val videoSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string("Short video title"),
                "aspectRatio" to Schema.enumeration(listOf("16:9", "9:16", "1:1"), "Target frame ratio"),
                "styleNotes" to Schema.string("Color grading, pacing, and sound direction"),
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "sceneNumber" to Schema.integer("1-indexed scene number"),
                            "title" to Schema.string("Scene label"),
                            "durationSeconds" to Schema.integer("Scene duration in seconds"),
                            "visualPrompt" to Schema.string("Prompt suitable for Nano Banana keyframe generation"),
                            "cameraMove" to Schema.string("Camera framing and movement"),
                            "transition" to Schema.string("Transition into next scene"),
                            "voiceover" to Schema.string("Spoken narration text"),
                            "audioCue" to Schema.string("Music/SFX cue")
                        )
                    ),
                    description = "Ordered list of video scenes"
                )
            )
        )
    }

    private val primaryVideoModel by lazy {
        Firebase.ai.generativeModel(
            modelName = DefaultCatalog.MODEL_GEMINI_HYDROGEN,
            systemInstruction = content {
                text("You are the ATLAS Video Composition Director. Produce cohesive, original multi-scene storyboards in structured JSON.")
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
                responseMimeType = "application/json"
                responseSchema = videoSchema
                maxOutputTokens = 6144
            }
        )
    }

    private val fallbackVideoModel by lazy {
        Firebase.ai.generativeModel(
            modelName = DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
            systemInstruction = content {
                text("You are the ATLAS Video Composition Director. Produce cohesive, original multi-scene storyboards in structured JSON.")
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
                responseMimeType = "application/json"
                responseSchema = videoSchema
                maxOutputTokens = 6144
            }
        )
    }

    suspend fun generateImage(
        prompt: String,
        modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ): Result<Bitmap> {
        return try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val response = imageModel(modelName).generateContent(prompt)
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }
            if (bitmap != null) Result.success(bitmap)
            else Result.failure(IllegalStateException("No image was returned by $modelName."))
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("Image generation timed out after 60 seconds."))
        } catch (e: QuotaExceededException) {
            Result.failure(Exception("Image generation quota exceeded. Requires Firebase Blaze plan or retry later."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image generation failed", e)
            Result.failure(e)
        }
    }

    suspend fun editImage(
        sourceBitmap: Bitmap,
        instruction: String,
        modelName: String = DefaultCatalog.MODEL_NANO_BANANA
    ): Result<Bitmap> {
        return try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val response = imageModel(modelName).generateContent(
                    content {
                        image(sourceBitmap)
                        text(instruction)
                    }
                )
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }
            if (bitmap != null) Result.success(bitmap)
            else Result.failure(IllegalStateException("No edited image was returned by $modelName."))
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("Image edit timed out after 60 seconds."))
        } catch (e: QuotaExceededException) {
            Result.failure(Exception("Image edit quota exceeded. Requires Firebase Blaze plan or retry later."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image edit failed", e)
            Result.failure(e)
        }
    }

    /**
     * Generates spoken audio/voiceover using Gemini 3.1 Flash TTS preview via Firebase AI Logic.
     * If audio bytes are unavailable from the model runtime, transparently returns the script text
     * plus a note so the caller can play via Android's native offline TextToSpeech engine.
     */
    suspend fun generateAudio(prompt: String, styleHint: String = "Clear, studio-quality narrator"): Result<GeneratedAudioAsset> {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) return Result.failure(IllegalArgumentException("Enter text or audio prompt first."))
        return try {
            val ttsModel = Firebase.ai.generativeModel(
                modelName = DefaultCatalog.MODEL_GEMINI_TTS,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                }
            )
            val fullPrompt = "Style: $styleHint.\nSpeak the following script naturally:\n$cleanPrompt"
            val result = withTimeout(AUDIO_TIMEOUT_MS) {
                val response = ttsModel.generateContent(fullPrompt)
                val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()
                val audioPart = parts.filterIsInstance<InlineDataPart>().firstOrNull {
                    it.mimeType.startsWith("audio/")
                }
                val textFallback = response.text?.trim().orEmpty()
                audioPart to textFallback
            }

            val audioPart = result.first
            if (audioPart != null) {
                val sampleRate = Regex("rate=(\\d+)").find(audioPart.mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000
                Result.success(
                    GeneratedAudioAsset(
                        prompt = cleanPrompt,
                        scriptText = cleanPrompt,
                        pcmBytes = audioPart.inlineData,
                        mimeType = audioPart.mimeType,
                        sampleRateHz = sampleRate,
                        modelUsed = DefaultCatalog.MODEL_GEMINI_TTS
                    )
                )
            } else {
                Result.success(
                    GeneratedAudioAsset(
                        prompt = cleanPrompt,
                        scriptText = result.second.ifBlank { cleanPrompt },
                        pcmBytes = null,
                        mimeType = "text/plain",
                        sampleRateHz = 24000,
                        modelUsed = DefaultCatalog.MODEL_GEMINI_TTS,
                        fallbackNote = "Cloud audio part was empty; use On-Device TTS preview below."
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini TTS failed; surfacing transparent error", e)
            Result.failure(e)
        }
    }

    /**
     * Generates a structured narration/SFX audio script via Gemini Flash-Lite.
     */
    suspend fun draftAudioScript(topic: String, tone: String): Result<String> {
        return try {
            val model = Firebase.ai.generativeModel(
                modelName = DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
                systemInstruction = content {
                    text("You are an audio producer. Write crisp voiceover scripts (no markdown headers) ready for speech synthesis.")
                },
                generationConfig = generationConfig {
                    thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
                }
            )
            val text = withTimeout(AUDIO_TIMEOUT_MS) {
                val sb = StringBuilder()
                model.generateContentStream("Write a short 30-second voiceover script about '$topic' in a $tone tone.").collect {
                    sb.append(it.text.orEmpty())
                }
                sb.toString().trim()
            }
            if (text.isBlank()) Result.failure(IllegalStateException("Empty script returned."))
            else Result.success(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generates a structured multi-scene video composition storyboard via Gemini 4 Hydrogen
     * (with automatic failover to Gemini 3.5 Flash-Lite).
     */
    suspend fun composeVideoStoryboard(
        concept: String,
        targetAspectRatio: String = "16:9",
        sceneCount: Int = 4
    ): Result<VideoCompositionPlan> {
        val safeCount = sceneCount.coerceIn(2, 8)
        val prompt = "Create a $safeCount-scene video composition storyboard for: '$concept'. Aspect ratio: $targetAspectRatio."
        return try {
            var modelUsed = DefaultCatalog.MODEL_GEMINI_HYDROGEN
            val raw = try {
                withTimeout(VIDEO_PLAN_TIMEOUT_MS) {
                    val sb = StringBuilder()
                    primaryVideoModel.generateContentStream(prompt).collect { sb.append(it.text.orEmpty()) }
                    sb.toString().trim()
                }
            } catch (e: CancellationException) {
                if (e !is TimeoutCancellationException) throw e
                modelUsed = DefaultCatalog.MODEL_GEMINI_FLASH_LITE
                withTimeout(VIDEO_PLAN_TIMEOUT_MS) {
                    val sb = StringBuilder()
                    fallbackVideoModel.generateContentStream(prompt).collect { sb.append(it.text.orEmpty()) }
                    sb.toString().trim()
                }
            } catch (e: Exception) {
                modelUsed = DefaultCatalog.MODEL_GEMINI_FLASH_LITE
                withTimeout(VIDEO_PLAN_TIMEOUT_MS) {
                    val sb = StringBuilder()
                    fallbackVideoModel.generateContentStream(prompt).collect { sb.append(it.text.orEmpty()) }
                    sb.toString().trim()
                }
            }

            if (raw.isBlank()) return Result.failure(IllegalStateException("Video composer returned empty JSON."))
            Result.success(parseVideoCompositionJson(raw, modelUsed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Video storyboard failed", e)
            Result.failure(e)
        }
    }

    suspend fun playPcmAudio(pcmBytes: ByteArray, sampleRateHz: Int = 24000): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(pcmBytes.size)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuffer)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcmBytes, 0, pcmBytes.size)
            track.play()
        }
    }

    companion object {
        fun parseVideoCompositionJson(rawJson: String, modelUsed: String): VideoCompositionPlan {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("scenes")
            val scenes = mutableListOf<VideoScene>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    scenes.add(
                        VideoScene(
                            sceneNumber = o.optInt("sceneNumber", i + 1),
                            title = o.optString("title", "Scene ${i + 1}"),
                            durationSeconds = o.optInt("durationSeconds", 5).coerceIn(1, 120),
                            visualPrompt = o.optString("visualPrompt", ""),
                            cameraMove = o.optString("cameraMove", "Static medium shot"),
                            transition = o.optString("transition", "Cut"),
                            voiceover = o.optString("voiceover", ""),
                            audioCue = o.optString("audioCue", "Ambient bed")
                        )
                    )
                }
            }
            return VideoCompositionPlan(
                title = root.optString("title", "ATLAS Composition"),
                aspectRatio = root.optString("aspectRatio", "16:9"),
                totalDurationSeconds = scenes.sumOf { it.durationSeconds },
                styleNotes = root.optString("styleNotes", ""),
                scenes = scenes,
                modelUsed = modelUsed
            )
        }

        fun wrapPcmAsWav(pcmBytes: ByteArray, sampleRateHz: Int = 24000, channels: Int = 1): ByteArray {
            val byteRate = sampleRateHz * channels * 2
            val out = ByteArrayOutputStream(44 + pcmBytes.size)
            fun writeInt(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
            fun writeShort(v: Short) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v).array())
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeInt(36 + pcmBytes.size)
            out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            writeInt(16) // PCM chunk size
            writeShort(1) // AudioFormat PCM
            writeShort(channels.toShort())
            writeInt(sampleRateHz)
            writeInt(byteRate)
            writeShort((channels * 2).toShort())
            writeShort(16) // Bits per sample
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeInt(pcmBytes.size)
            out.write(pcmBytes)
            return out.toByteArray()
        }
    }
}
