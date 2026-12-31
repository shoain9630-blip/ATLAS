package com.example

import com.example.core.ai.MemoryIntelligence
import com.example.core.model.MemoryRecord
import org.junit.Assert.*
import org.junit.Test

class MemoryIntelligenceTest {
    @Test fun projectMemoryIsIsolatedUnlessCrossProjectRetrievalIsExplicit() {
        val global = MemoryRecord(id = "global", title = "Atlas", content = "Atlas core global notes", importance = 8L)
        val p1 = MemoryRecord(id = "p1", title = "Atlas", content = "Atlas project one design", projectId = "project-1", importance = 9L)
        val p2 = MemoryRecord(id = "p2", title = "Atlas", content = "Atlas project two design", projectId = "project-2", importance = 9L)
        val normal = MemoryIntelligence.retrieve("Atlas design", listOf(global, p1, p2), projectId = "project-1")
        assertEquals(setOf("global", "p1"), normal.map { it.id }.toSet())
        val cross = MemoryIntelligence.retrieve("Atlas design", listOf(global, p1, p2), allowCrossProject = true)
        assertEquals(setOf("global", "p1", "p2"), cross.map { it.id }.toSet())
    }

    @Test fun duplicateDetectionNeverMergesDifferentAgentOrProjectScopes() {
        val candidate = MemoryIntelligence.Candidate("Atlas preference", "Use cyan accents in Atlas", "PREFERENCE", 8L, emptyList(), "Use cyan accents", MemoryIntelligence.fingerprint("Use cyan accents", "p1", "a1"), projectId = "p1", agentId = "a1")
        val otherProject = MemoryRecord(id = "other-project", title = "Atlas preference", content = "Use cyan accents in Atlas", projectId = "p2", agentId = "a1")
        val otherAgent = MemoryRecord(id = "other-agent", title = "Atlas preference", content = "Use cyan accents in Atlas", projectId = "p1", agentId = "a2")
        assertNull(MemoryIntelligence.findDuplicate(candidate, listOf(otherProject, otherAgent)))
    }
}
