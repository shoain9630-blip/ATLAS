package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.WorkspacePrefsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkspacePrefsRepositoryTest {
    @Test
    fun learningFeedbackSurvivesRepositoryRecreation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstRepository = WorkspacePrefsRepository(context)
        val category = "persistence-regression"

        firstRepository.recordLearningFeedback(category, helpful = true)
        firstRepository.recordLearningFeedback(category, helpful = true)
        val firstSnapshot = withTimeout(5_000L) {
            firstRepository.learningFeedback.first { it[category] == 2L }
        }
        assertEquals(2L, firstSnapshot[category])

        val recreatedRepository = WorkspacePrefsRepository(context)
        val restoredSnapshot = withTimeout(5_000L) {
            recreatedRepository.learningFeedback.first { it.containsKey(category) }
        }
        assertEquals(2L, restoredSnapshot[category])
    }
}
