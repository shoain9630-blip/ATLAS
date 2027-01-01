package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.WakeWordMonitorBus
import com.example.core.ai.WakeWordPreferences
import com.example.core.data.WorkspacePrefsRepository
import com.example.core.model.TerminalEntry
import com.example.core.security.AtlasExportEngine
import com.example.core.security.GuardianVault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WakeWordAndExportArchiveTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun wakeWordThresholdAndRmsMathBehaveCorrectly() {
        val lowSens = WakeWordPreferences(sensitivity = 0.2f)
        val highSens = WakeWordPreferences(sensitivity = 0.95f)
        assertTrue(highSens.triggerThreshold < lowSens.triggerThreshold)
        assertTrue(highSens.triggerThresholdDb < lowSens.triggerThresholdDb)

        val silence = ShortArray(256) { 0 }
        val (silentLevel, silentDb) = WakeWordMonitorBus.computeNormalizedRms(silence, silence.size)
        assertEquals(0f, silentLevel, 0.001f)
        assertEquals(-60, silentDb)

        val loud = ShortArray(256) { 12000 }
        val (loudLevel, loudDb) = WakeWordMonitorBus.computeNormalizedRms(loud, loud.size)
        assertTrue(loudLevel > 0.5f)
        assertTrue(loudDb > -15)

        assertTrue(WakeWordMonitorBus.matchesWakePhrase("Hey, Atlas! Check status.", "Hey ATLAS"))
        assertFalse(WakeWordMonitorBus.matchesWakePhrase("What is the weather tomorrow", "Hey ATLAS"))
    }

    @Test
    fun dataStorePersistsWakeWordSettings() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = WorkspacePrefsRepository(context)
        repo.setWakeWordPhrase("OK ATLAS")
        repo.setWakeWordSensitivity(0.85f)
        repo.setWakeWordContinuousListening(true)
        repo.setWakeWordChime(false)

        val loaded = repo.wakeWordPreferences.first()
        assertEquals("OK ATLAS", loaded.phrase)
        assertEquals(0.85f, loaded.sensitivity, 0.001f)
        assertTrue(loaded.continuousListening)
        assertFalse(loaded.chimeOnDetect)
    }

    @Test
    fun terminalArchiveEncryptsAndRedactsSecrets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = GuardianVault(context)
        val exporter = AtlasExportEngine(vault, tempDir.root)

        val fakeToken = "glpat-abcdef1234567890wxyz"
        val entries = listOf(
            TerminalEntry(
                id = 1L,
                command = "echo $fakeToken",
                output = "printed $fakeToken",
                isError = false,
                workingDir = "/workspace",
                timestampMs = 1700000000000L
            )
        )

        val json = exporter.buildTerminalTranscriptJson(entries, redact = true)
        assertFalse(json.contains(fakeToken))
        assertTrue(json.contains("[REDACTED_SECRET]"))

        val md = exporter.buildTerminalTranscriptMarkdown(entries, redact = true)
        assertTrue(md.contains("# ATLAS CORE — Sandboxed Terminal Transcript"))
        assertFalse(md.contains(fakeToken))

        val archiveRes = exporter.exportEncryptedArchive("terminal_session", "json", json, encrypted = true, redacted = true)
        assertTrue(archiveRes.isSuccess)
        val bundle = archiveRes.getOrThrow()
        assertTrue(bundle.file.name.endsWith(".json.enc"))
        val cipherOnDisk = bundle.file.readText()
        assertFalse(cipherOnDisk.contains("ATLAS_SANDBOXED_TERMINAL"))

        val decrypted = vault.decryptPayload(cipherOnDisk)
        assertTrue(decrypted.isSuccess)
        assertTrue(decrypted.getOrThrow().contains("ATLAS_SANDBOXED_TERMINAL"))
    }
}
