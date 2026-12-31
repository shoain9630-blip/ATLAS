package com.example.core.ai

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** An installed LiteRT-LM model stored in app-private files, never in the APK. */
data class InstalledLocalModel(
    val fileName: String,
    val sizeBytes: Long,
    val lastModified: Long
)

object LocalModelPolicy {
    private const val GB = 1024L * 1024L * 1024L
    private const val MB = 1024L * 1024L

    /** Conservative admission gate to reduce OOM risk on low-memory phones. */
    fun canLoad(totalRamBytes: Long, availableRamBytes: Long, modelBytes: Long): Boolean =
        totalRamBytes >= 3L * GB &&
            modelBytes in 1L..(2L * GB) &&
            availableRamBytes >= maxOf(700L * MB, (modelBytes * 3L) / 2L)
}

class LocalModelStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "local-models").apply { mkdirs() }

    fun listModels(): List<InstalledLocalModel> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension.equals("litertlm", ignoreCase = true) }
        .sortedBy { it.name.lowercase() }
        .map { InstalledLocalModel(it.name, it.length(), it.lastModified()) }

    fun resolve(fileName: String): File {
        require(fileName.matches(Regex("[A-Za-z0-9._-]{1,100}\\.litertlm"))) { "Invalid model file name." }
        val file = File(directory, fileName).canonicalFile
        require(file.parentFile == directory.canonicalFile && file.isFile && file.length() > 0L) {
            "Installed model file was not found."
        }
        return file
    }

    fun delete(fileName: String) {
        val file = resolve(fileName)
        check(file.delete()) { "Could not remove model file from app storage." }
    }

    suspend fun download(
        displayName: String,
        downloadUrl: String,
        expectedSha256: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        require(displayName.matches(Regex("[A-Za-z0-9._-]{1,80}"))) { "Use letters, numbers, dot, dash or underscore for the model name." }
        require(expectedSha256.matches(Regex("(?i)[a-f0-9]{64}"))) { "A valid 64-character SHA-256 checksum is required." }
        val url = URL(downloadUrl.trim())
        require(url.protocol.equals("https", ignoreCase = true) && url.host.isNotBlank() && url.userInfo == null) {
            "Model downloads must use a valid HTTPS URL."
        }
        val destination = File(directory, "$displayName.litertlm")
        require(!destination.exists()) { "A model with this name is already installed. Delete it first to replace it." }
        val temporary = File(directory, "$displayName.download")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        try {
            connection.connect()
            require(connection.url.protocol.equals("https", ignoreCase = true)) { "Model download redirected away from HTTPS." }
            require(connection.responseCode in 200..299) { "Model download failed (HTTP ${connection.responseCode})." }
            val expectedLength = connection.contentLengthLong
            require(expectedLength <= 2L * 1024L * 1024L * 1024L) { "Model exceeds the 2 GB per-file safety limit." }
            val requiredSpace = (if (expectedLength > 0L) expectedLength else 512L * 1024L * 1024L) + 128L * 1024L * 1024L
            require(directory.usableSpace >= requiredSpace) { "Not enough free storage for this model and a temporary download." }
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        require(downloaded <= 2L * 1024L * 1024L * 1024L) { "Model exceeds the 2 GB per-file safety limit." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        onProgress(downloaded, expectedLength)
                    }
                }
            }
            require(downloaded > 0L && (expectedLength <= 0L || downloaded == expectedLength)) { "Downloaded model size does not match the server response." }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(actualHash.equals(expectedSha256, ignoreCase = true)) { "SHA-256 verification failed. The downloaded model was discarded." }
            check(temporary.renameTo(destination)) { "Could not finalize the verified model file." }
            destination
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }
}

data class NativeLocalGenerationResult(val text: String, val modelName: String, val latencyMs: Long)

/** Owns one LiteRT-LM Engine and Conversation. All native work is serialized off the UI thread. */
class NativeLocalModelRuntime(private val context: Context) {
    private val mutex = Mutex()
    @Volatile private var engine: Engine? = null
    private var conversation: Conversation? = null
    @Volatile var loadedModelPath: String? = null
        private set

    val isLoaded: Boolean get() = engine != null && conversation != null
    val loadedModelName: String get() = loadedModelPath?.let { File(it).nameWithoutExtension }.orEmpty()

    suspend fun load(modelFile: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(modelFile.isFile && modelFile.extension.equals("litertlm", ignoreCase = true)) {
                "Choose an installed .litertlm model file."
            }
            val canonical = modelFile.canonicalPath
            if (loadedModelPath == canonical && isLoaded) return@withLock
            releaseLocked()
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            require(LocalModelPolicy.canLoad(memory.totalMem, memory.availMem, modelFile.length())) {
                "This device does not currently have enough free RAM for a safe local model load. Close other apps or choose a smaller quantized model."
            }
            val candidate = Engine(EngineConfig(
                modelPath = canonical,
                backend = Backend.CPU(),
                cacheDir = context.cacheDir.path
            ))
            // Do not publish or close the candidate unless initialization completed successfully.
            candidate.initialize()
            val session = candidate.createConversation(ConversationConfig(
                systemInstruction = Contents.of("You are QUEEN AI running locally inside ATLAS CORE. Work offline, be accurate, and never claim an action was performed unless it was actually performed.")
            ))
            engine = candidate
            conversation = session
            loadedModelPath = canonical
        }
    }

    suspend fun generate(prompt: String): NativeLocalGenerationResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(prompt.isNotBlank()) { "Prompt is empty." }
            val session = checkNotNull(conversation) { "No native local model is loaded." }
            val started = System.currentTimeMillis()
            val output = StringBuilder()
            session.sendMessageAsync(prompt).collect { chunk -> output.append(chunk.toString()) }
            val text = output.toString().trim()
            check(text.isNotBlank()) { "The local model returned an empty response." }
            NativeLocalGenerationResult(text, loadedModelName, (System.currentTimeMillis() - started).coerceAtLeast(1L))
        }
    }

    /** Creates a fresh conversation for one agent task so one specialist cannot inherit another's chat context. */
    suspend fun generateIsolated(prompt: String): NativeLocalGenerationResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(prompt.isNotBlank()) { "Prompt is empty." }
            val activeEngine = checkNotNull(engine) { "No native local model is loaded." }
            val started = System.currentTimeMillis()
            val session = activeEngine.createConversation(ConversationConfig(
                systemInstruction = Contents.of("You are a specialist worker inside ATLAS CORE. Complete only the assigned task, respect the supplied private memory scope, and state uncertainty honestly.")
            ))
            try {
                val output = StringBuilder()
                session.sendMessageAsync(prompt).collect { chunk -> output.append(chunk.toString()) }
                val text = output.toString().trim()
                check(text.isNotBlank()) { "The isolated local agent returned an empty response." }
                NativeLocalGenerationResult(text, loadedModelName, (System.currentTimeMillis() - started).coerceAtLeast(1L))
            } finally {
                session.close()
            }
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) { mutex.withLock { releaseLocked() } }

    private fun releaseLocked() {
        val conversationToClose = conversation
        val engineToClose = engine
        conversation = null
        engine = null
        loadedModelPath = null
        val conversationResult = runCatching { conversationToClose?.close() }
        val engineResult = runCatching { engineToClose?.close() }
        conversationResult.exceptionOrNull()?.let { throw it }
        engineResult.exceptionOrNull()?.let { throw it }
    }
}
