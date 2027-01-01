package com.example.core.data

import com.example.core.model.MemoryRecord
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

data class MemorySearchHit(
    val record: MemoryRecord,
    val score: Float,
    val cosineSimilarity: Float,
    val lexicalBoost: Float,
    val relationBoost: Float
)

data class DuplicateMemoryPair(
    val first: MemoryRecord,
    val second: MemoryRecord,
    val similarity: Float
)

data class IndexedMemorySnapshot(
    val records: List<MemoryRecord>,
    val vectorsById: Map<String, FloatArray>,
    val restoredFromDisk: Boolean,
    val savedAtMs: Long
)

/**
 * Pure-Kotlin local Vector & Relational Memory Vault.
 * Computes deterministic 128-dimensional L2-normalized embeddings from word unigrams,
 * word bigrams, and character trigrams (signed feature hashing), runs cosine similarity
 * and hybrid relational search, detects near-duplicates, blocks likely secrets, and
 * persists a local snapshot for instant restart restoration.
 */
class MemoryVectorVault(
    private val snapshotFile: File? = null,
    private val secretChecker: (String) -> Boolean = Companion::defaultSecretCheck
) {
    private val vectorCache = mutableMapOf<String, FloatArray>()

    @Volatile
    var lastSavedAtMs: Long = 0L
        private set

    fun embed(text: String): FloatArray {
        val vector = FloatArray(VECTOR_DIM)
        val normalized = text.lowercase().replace(Regex("[^a-z0-9 ]+"), " ").trim()
        if (normalized.isEmpty()) return vector

        val tokens = normalized.split(Regex("\\s+")).filter { it.length >= 2 }
        // Word unigrams (strongest weight)
        for (token in tokens) {
            accumulateFeature(vector, "u:$token", 1.8f)
            // Character 3-grams for morphological/Hinglish tolerance
            if (token.length >= 3) {
                for (i in 0..token.length - 3) {
                    accumulateFeature(vector, "c:${token.substring(i, i + 3)}", 0.45f)
                }
            }
        }
        // Word bigrams for phrase semantics
        for (i in 0 until tokens.size - 1) {
            accumulateFeature(vector, "b:${tokens[i]}_${tokens[i + 1]}", 1.15f)
        }
        return normalizeL2(vector)
    }

    fun embedRecord(record: MemoryRecord): FloatArray {
        val text = buildString {
            append(record.title).append(' ')
            append(record.title).append(' ')
            append(record.category).append(' ')
            append(record.tags.joinToString(" ")).append(' ')
            append(record.content)
        }
        return embed(text)
    }

    fun indexRecords(records: List<MemoryRecord>): Int {
        vectorCache.clear()
        val safeRecords = records.filterNot { isSecretLike(it) }
        for (record in safeRecords) {
            if (record.id.isNotBlank()) {
                vectorCache[record.id] = embedRecord(record)
            }
        }
        return vectorCache.size
    }

    fun vectorFor(record: MemoryRecord): FloatArray {
        if (record.id.isNotBlank()) {
            vectorCache[record.id]?.let { return it }
        }
        return embedRecord(record).also {
            if (record.id.isNotBlank()) vectorCache[record.id] = it
        }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-8f) 0f else (dot / denom).coerceIn(0f, 1f)
    }

    /**
     * Hybrid search combining vector cosine similarity, lexical keyword overlap,
     * memory importance, and relational graph link boost.
     */
    fun hybridSearch(
        query: String,
        records: List<MemoryRecord>,
        limit: Int = 10,
        categoryFilter: String? = null
    ): List<MemorySearchHit> {
        val filtered = if (categoryFilter.isNullOrBlank() || categoryFilter == "ALL") {
            records
        } else {
            records.filter { it.category == categoryFilter }
        }
        if (filtered.isEmpty()) return emptyList()

        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return filtered
                .sortedWith(compareByDescending<MemoryRecord> { it.importance }.thenByDescending { it.relationLinks.size })
                .take(limit)
                .map {
                    MemorySearchHit(
                        record = it,
                        score = (it.importance / 10f).coerceIn(0f, 1f),
                        cosineSimilarity = 0f,
                        lexicalBoost = 0f,
                        relationBoost = (it.relationLinks.size * 0.05f).coerceAtMost(0.25f)
                    )
                }
        }

        val queryVector = embed(cleanQuery)
        val queryTerms = cleanQuery.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }.toSet()

        // First pass: vector + lexical score per memory
        val baseScores = filtered.map { record ->
            val vec = vectorFor(record)
            val cosine = cosineSimilarity(queryVector, vec)
            val haystack = "${record.title} ${record.content} ${record.tags.joinToString(" ")}".lowercase()
            val lexicalMatches = if (queryTerms.isEmpty()) 0 else queryTerms.count { it in haystack }
            val lexicalBoost = if (queryTerms.isEmpty()) 0f else (lexicalMatches.toFloat() / queryTerms.size) * 0.35f
            val importanceBoost = (record.importance.coerceIn(1L, 10L) / 10f) * 0.15f
            Triple(record, cosine, lexicalBoost + importanceBoost)
        }

        val strongMatchIds = baseScores
            .filter { it.second >= 0.25f || it.third >= 0.28f }
            .map { it.first.id }
            .filter { it.isNotBlank() }
            .toSet()

        return baseScores
            .map { (record, cosine, lexAndImp) ->
                val linkedMatches = record.relationLinks.count { it in strongMatchIds }
                val relationBoost = (linkedMatches * 0.12f).coerceAtMost(0.24f)
                val totalScore = (cosine * 0.65f + lexAndImp + relationBoost).coerceIn(0f, 1.5f)
                MemorySearchHit(
                    record = record,
                    score = totalScore,
                    cosineSimilarity = cosine,
                    lexicalBoost = lexAndImp,
                    relationBoost = relationBoost
                )
            }
            .sortedByDescending { it.score }
            .take(limit)
    }

    fun findDuplicates(records: List<MemoryRecord>, threshold: Float = 0.86f): List<DuplicateMemoryPair> {
        val pairs = mutableListOf<DuplicateMemoryPair>()
        for (i in records.indices) {
            val first = records[i]
            val vecA = vectorFor(first)
            for (j in i + 1 until records.size) {
                val second = records[j]
                val vecB = vectorFor(second)
                val sim = cosineSimilarity(vecA, vecB)
                if (sim >= threshold) {
                    pairs.add(DuplicateMemoryPair(first, second, sim))
                }
            }
        }
        return pairs.sortedByDescending { it.similarity }
    }

    fun persistSnapshot(records: List<MemoryRecord>): Result<Int> {
        val file = snapshotFile ?: return Result.success(indexRecords(records))
        return runCatching {
            file.parentFile?.mkdirs()
            val safeRecords = records.filterNot { isSecretLike(it) }
            indexRecords(safeRecords)
            val savedAt = System.currentTimeMillis()
            val lines = mutableListOf("META|$savedAt|$VECTOR_DIM")
            for (record in safeRecords) {
                val vec = vectorFor(record)
                val encodedVec = vec.joinToString(",") { "%.4f".format(java.util.Locale.US, it) }
                lines.add(
                    listOf(
                        "MEM",
                        esc(record.id),
                        esc(record.userId),
                        esc(record.category),
                        esc(record.title),
                        esc(record.content),
                        esc(record.tags.joinToString(";")),
                        record.importance.toString(),
                        esc(record.sourceChatId),
                        esc(record.relationLinks.joinToString(";")),
                        encodedVec
                    ).joinToString("|")
                )
            }
            file.writeText(lines.joinToString("\n"))
            lastSavedAtMs = savedAt
            safeRecords.size
        }
    }

    fun restoreSnapshot(): IndexedMemorySnapshot {
        val file = snapshotFile
        if (file == null || !file.exists()) {
            return IndexedMemorySnapshot(emptyList(), emptyMap(), restoredFromDisk = false, savedAtMs = 0L)
        }
        return runCatching {
            val restoredRecords = mutableListOf<MemoryRecord>()
            val restoredVectors = mutableMapOf<String, FloatArray>()
            var savedAt = 0L

            file.readLines().forEach { line ->
                val parts = line.split("|")
                when (parts.firstOrNull()) {
                    "META" -> if (parts.size >= 2) savedAt = parts[1].toLongOrNull() ?: 0L
                    "MEM" -> if (parts.size >= 11) {
                        val id = unesc(parts[1])
                        val record = MemoryRecord(
                            id = id,
                            userId = unesc(parts[2]),
                            category = unesc(parts[3]),
                            title = unesc(parts[4]),
                            content = unesc(parts[5]),
                            tags = unesc(parts[6]).split(";").filter { it.isNotBlank() },
                            importance = parts[7].toLongOrNull() ?: 5L,
                            sourceChatId = unesc(parts[8]),
                            relationLinks = unesc(parts[9]).split(";").filter { it.isNotBlank() }
                        )
                        if (!isSecretLike(record)) {
                            restoredRecords.add(record)
                            val vec = parts[10].split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
                            if (vec.size == VECTOR_DIM) {
                                restoredVectors[id] = vec
                                vectorCache[id] = vec
                            } else {
                                val recomputed = embedRecord(record)
                                restoredVectors[id] = recomputed
                                vectorCache[id] = recomputed
                            }
                        }
                    }
                }
            }
            lastSavedAtMs = savedAt
            IndexedMemorySnapshot(
                records = restoredRecords,
                vectorsById = restoredVectors,
                restoredFromDisk = true,
                savedAtMs = savedAt
            )
        }.getOrElse {
            IndexedMemorySnapshot(emptyList(), emptyMap(), restoredFromDisk = false, savedAtMs = 0L)
        }
    }

    fun indexedCount(): Int = vectorCache.size

    private fun isSecretLike(record: MemoryRecord): Boolean =
        secretChecker(record.title) || secretChecker(record.content)

    private fun accumulateFeature(vector: FloatArray, feature: String, weight: Float) {
        val h = feature.hashCode()
        val index = abs(h) % VECTOR_DIM
        val sign = if ((h ushr 31) == 0) 1f else -1f
        vector[index] += sign * weight
    }

    private fun normalizeL2(vector: FloatArray): FloatArray {
        var sumSq = 0f
        for (v in vector) sumSq += v * v
        val norm = sqrt(sumSq)
        if (norm <= 1e-8f) return vector
        return FloatArray(vector.size) { vector[it] / norm }
    }

    private fun esc(value: String): String =
        value.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "\\n").replace("\r", "")

    private fun unesc(value: String): String =
        value.replace("\\n", "\n").replace("\\p", "|").replace("\\\\", "\\")

    companion object {
        const val VECTOR_DIM = 128

        fun defaultSecretCheck(text: String): Boolean {
            val patterns = listOf(
                Regex("""sk-[A-Za-z0-9_\-]{16,}"""),
                Regex("""ghp_[A-Za-z0-9]{20,}"""),
                Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
                Regex("""AIza[0-9A-Za-z_\-]{25,}"""),
                Regex("""AKIA[0-9A-Z]{16}"""),
                Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----""")
            )
            return patterns.any { it.containsMatchIn(text) }
        }
    }
}
