package com.example.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.TerminalEntry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TerminalSessionStoreTest {
    @Test
    fun restoresMultipleSessionsActiveTabHistoryAndWorkingDirectory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("atlas_terminal_sessions", Context.MODE_PRIVATE).edit().clear().commit()
        val root = File(context.filesDir, "terminal-session-test").apply { mkdirs() }
        File(root, "projects").mkdirs()
        val store = TerminalSessionStore(context)
        val sessions = listOf(
            TerminalSessionRecord(
                "build", "Build", "projects",
                listOf(TerminalEntry(7L, "pwd", "/workspace/projects", false, "/workspace/projects", 100L)),
                10L, 20L
            ),
            TerminalSessionRecord("notes", "Notes", "", emptyList(), 30L, 40L)
        )

        store.save(sessions, "notes")
        val restored = store.load(root)

        assertEquals(2, restored.sessions.size)
        assertEquals("notes", restored.activeSessionId)
        assertEquals("projects", restored.sessions.first().workingDirectory)
        assertEquals("pwd", restored.sessions.first().history.single().command)
        assertEquals("Notes", restored.sessions.last().name)
    }

    @Test
    fun rejectsWorkingDirectoriesOutsideWorkspace() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("atlas_terminal_sessions", Context.MODE_PRIVATE).edit().clear().commit()
        val root = File(context.filesDir, "terminal-session-sandbox-test").apply { mkdirs() }
        val store = TerminalSessionStore(context)

        store.save(listOf(TerminalSessionRecord("safe", "Safe", "../outside", emptyList(), 1L, 1L)), "safe")
        val restored = store.load(root)

        assertEquals("", restored.sessions.single().workingDirectory)
        assertTrue(restored.sessions.single().id == "safe")
    }
}
