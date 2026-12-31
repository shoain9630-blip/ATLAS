package com.example

import com.example.core.ai.WikipediaKnowledgeResearchProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WikipediaKnowledgeResearchProviderTest {
    @Test fun parsesOnlyIdentifiableHttpsWikipediaEvidence() {
        val json = """{"query":{"search":[
            {"pageid":123,"title":"Kotlin","snippet":"A <span>programming</span> language."},
            {"pageid":0,"title":"Invalid","snippet":"Missing page id."},
            {"pageid":456,"title":"   ","snippet":"No title."},
            {"pageid":789,"title":"Empty excerpt","snippet":""}
        ]}}"""
        val results = WikipediaKnowledgeResearchProvider().parseSearchResponse(json, 42L)
        assertEquals(1, results.size)
        assertEquals("wikipedia:123", results.single().sourceId)
        assertEquals("https://en.wikipedia.org/?curid=123", results.single().uri)
        assertEquals("A programming language.", results.single().excerpt)
        assertEquals(42L, results.single().retrievedAtMs)
        assertEquals(0.5, results.single().trust, 0.0)
    }

    @Test fun malformedPayloadDoesNotProduceEvidence() {
        assertTrue(WikipediaKnowledgeResearchProvider().parseSearchResponse("{}", 1L).isEmpty())
    }
}
