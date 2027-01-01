package com.example

import com.example.core.automation.AtlasEventType
import com.example.core.automation.AtlasSchedulerEngine
import com.example.core.automation.CronScheduleParser
import com.example.core.automation.ScheduledTriggerRule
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SchedulerAndCronTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun cronParserHandlesStandardAndClampsShortIntervals() {
        val hourly = CronScheduleParser.parse("@hourly")
        assertTrue(hourly.valid)
        assertEquals(60L, hourly.intervalMinutes)

        val daily = CronScheduleParser.parse("@daily")
        assertTrue(daily.valid)
        assertEquals(1440L, daily.intervalMinutes)

        val shortInterval = CronScheduleParser.parse("*/5 * * * *")
        assertTrue(shortInterval.valid)
        assertEquals(15L, shortInterval.intervalMinutes)
        assertTrue(shortInterval.humanLabel.contains("15m"))

        val exactDaily = CronScheduleParser.parse("30 9 * * *")
        assertTrue(exactDaily.valid)
        assertEquals("Daily at 09:30", exactDaily.humanLabel)

        val invalid = CronScheduleParser.parse("99 99 * * *")
        assertFalse(invalid.valid)
    }

    @Test
    fun schedulerPersistsRulesAndFiresMatchingEvent() = runTest {
        val rulesFile = File(tempDir.root, "rules.json")
        val historyFile = File(tempDir.root, "history.json")
        val fired = mutableListOf<String>()

        val engine = AtlasSchedulerEngine(
            context = null,
            storageFile = rulesFile,
            historyFile = historyFile,
            onSequenceTriggered = { rule, _ -> fired.add(rule.name) }
        )

        val rule = ScheduledTriggerRule(
            id = "rule-1",
            name = "Council Follow-up",
            eventType = AtlasEventType.COUNCIL_COMPLETED,
            agentSequence = listOf("QUEEN AI", "Memory"),
            goalPrompt = "Summarize consensus decisions",
            requireApproval = false
        )
        assertTrue(engine.registerRule(rule).isSuccess)

        val paused = ScheduledTriggerRule(
            id = "rule-2",
            name = "Paused Hook",
            eventType = AtlasEventType.COUNCIL_COMPLETED,
            goalPrompt = "Should not fire",
            enabled = false
        )
        assertTrue(engine.registerRule(paused).isSuccess)

        val results = engine.emitEvent(AtlasEventType.COUNCIL_COMPLETED, "Test debate done")
        assertEquals(1, results.size)
        assertEquals("TRIGGERED", results.first().status)
        assertEquals(listOf("Council Follow-up"), fired)

        // Reload from disk to verify persistence across restarts
        val reloaded = AtlasSchedulerEngine(context = null, storageFile = rulesFile, historyFile = historyFile)
        assertEquals(2, reloaded.rules.value.size)
        assertEquals(1, reloaded.history.value.size)
        assertEquals("Council Follow-up", reloaded.history.value.first().ruleName)
    }

    @Test
    fun schedulerRejectsInvalidCronRule() {
        val engine = AtlasSchedulerEngine(
            context = null,
            storageFile = File(tempDir.root, "rules.json"),
            historyFile = File(tempDir.root, "history.json")
        )
        val bad = ScheduledTriggerRule(
            name = "Broken Cron",
            eventType = AtlasEventType.SCHEDULE_CRON,
            cronExpression = "not-a-cron",
            goalPrompt = "Check health"
        )
        assertTrue(engine.registerRule(bad).isFailure)
    }
}
