package com.example

import com.example.core.ai.WakePhraseMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseMatcherTest {
    @Test fun recognizesHeyAtlasPhrase() {
        assertTrue(WakePhraseMatcher.matches("Hey ATLAS"))
        assertTrue(WakePhraseMatcher.matches("hey, Atlas!"))
        assertTrue(WakePhraseMatcher.matches("please wake up, hey atlas"))
    }

    @Test fun rejectsUnrelatedSpeech() {
        assertFalse(WakePhraseMatcher.matches(""))
        assertFalse(WakePhraseMatcher.matches("hello assistant"))
        assertFalse(WakePhraseMatcher.matches("atlas core settings"))
    }
}
