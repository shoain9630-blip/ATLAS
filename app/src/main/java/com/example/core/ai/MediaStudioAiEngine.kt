package com.example.core.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.core.model.DefaultCatalog
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

private const val TAG = "MediaStudioAiEngine"
private const val IMAGE_TIMEOUT_MS = 60_000L

/**
 * Runtime image generation & editing backed by Firebase AI Logic (gemini-nano-banana-2.1).
 * Surfaces genuine errors transparently; never returns mock canvas artwork.
 */
class MediaStudioAiEngine {

    private val imageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = DefaultCatalog.MODEL_NANO_BANANA,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    suspend fun generateImage(prompt: String): Result<Bitmap> {
        return try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val response = imageModel.generateContent(prompt)
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }
            if (bitmap != null) Result.success(bitmap)
            else Result.failure(IllegalStateException("No image was returned by ${DefaultCatalog.MODEL_NANO_BANANA}."))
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

    suspend fun editImage(sourceBitmap: Bitmap, instruction: String): Result<Bitmap> {
        return try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val response = imageModel.generateContent(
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
            else Result.failure(IllegalStateException("No edited image was returned by ${DefaultCatalog.MODEL_NANO_BANANA}."))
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
}
