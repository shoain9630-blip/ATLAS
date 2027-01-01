package com.example

import com.example.core.data.MemoryVectorVault
import com.example.core.model.MemoryCategory
import com.example.core.model.MemoryRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class MemoryVectorVaultTest {

    @Test
    fun producesDeterministicNormalizedEmbeddingsAndCosineSimilarity() {
        val vault = MemoryVectorVault()
        val v1 = vault.embed("Kotlin Jetpack Compose Android architecture")
        val v2 = vault.embed("Kotlin Jetpack Compose Android architecture")
        val v3 = vault.embed("baking sourdough bread recipe oven temperature")

        assertEquals(MemoryVectorVault.VECTOR_DIM, v1.size)
        val norm = sqrt(v1.fold(0f) { acc, f -> acc + f * f })
        assertTrue(abs(norm - 1f) < 0.01f)

        val sameSim = vault.cosineSimilarity(v1, v2)
        val diffSim = vault.cosineSimilarity(v1, v3)
        assertTrue("Expected identical cosine ~1.0, got $sameSim", sameSim > 0.99f)
        assertTrue("Expected unrelated cosine < similar", diffSim < sameSim)
    }

    @Test
    fun hybridSearchRanksSemanticAndRelationLinkedMemoriesHigher() {
        val vault = MemoryVectorVault()
        val target = MemoryRecord(
            id = "m_kotlin",
            category = MemoryCategory.PROJECT.name,
            title = "Android Architecture Spec",
            content = "Use MVVM ViewModel StateFlow with Jetpack Compose Material 3",
            tags = listOf("android", "compose"),
            importance = 8L
        )
        val linked = MemoryRecord(
            id = "m_nav",
            category = MemoryCategory.PROJECT.name,
            title = "Design System Rule",
            content = "Obsidian charcoal theme with cyan accent and zero purple",
            tags = listOf("theme"),
            importance = 5L,
            relationLinks = listOf("m_kotlin")
        )
        val unrelated = MemoryRecord(
            id = "m_food",
            category = MemoryCategory.PREFERENCE.name,
            title = "Grocery List",
            content = "Apples bananas milk oatmeal coffee beans",
            tags = listOf("shopping"),
            importance = 6L
        )

        val hits = vault.hybridSearch("Jetpack Compose MVVM architecture", listOf(unrelated, linked, target))
        assertEquals("m_kotlin", hits.first().record.id)
        val linkedHit = hits.first { it.record.id == "m_nav" }
        assertTrue("Expected relation boost on linked memory", linkedHit.relationBoost > 0f)
    }

    @Test
    fun detectsNearDuplicatesAndBlocksSecretsDuringPersistence() {
        val snapshot = File.createTempFile("atlas_vec_", ".dat").apply { deleteOnExit() }
        val vault = MemoryVectorVault(snapshotFile = snapshot)

        val dup1 = MemoryRecord(
            id = "d1",
            category = MemoryCategory.LONG_TERM.name,
            title = "Atlas Release Policy",
            content = "Always run unit tests and assembleDebug before shipping Android builds"
        )
        val dup2 = MemoryRecord(
            id = "d2",
            category = MemoryCategory.LONG_TERM.name,
            title = "Atlas Release Policy",
            content = "Always run unit tests and assembleDebug before shipping Android builds"
        )
        val secret = MemoryRecord(
            id = "sec1",
            category = MemoryCategory.WORKING.name,
            title = "OpenAI Key",
            content = "sk-1234567890abcdefghijklmnop"
        )

        val duplicates = vault.findDuplicates(listOf(dup1, dup2))
        assertEquals(1, duplicates.size)
        assertTrue(duplicates.first().similarity > 0.98f)

        val savedCount = vault.persistSnapshot(listOf(dup1, dup2, secret)).getOrThrow()
        assertEquals(2, savedCount)

        // Restore into a fresh vault instance to verify restart restoration
        val freshVault = MemoryVectorVault(snapshotFile = snapshot)
        val restored = freshVault.restoreSnapshot()
        assertTrue(restored.restoredFromDisk)
        assertEquals(2, restored.records.size)
        assertEquals(2, restored.vectorsById.size)
        assertFalse(restored.records.any { it.id == "sec1" })
        snapshot.delete()
    }
}
