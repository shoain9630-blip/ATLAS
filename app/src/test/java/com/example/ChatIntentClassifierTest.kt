package com.example

import com.example.core.execution.ChatIntentClassifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatIntentClassifierTest {
    @Test fun casualMessagesStayInChat() {
        listOf("I love you ✨", "Hi ATLAS", "What are you doing?", "Tell me a joke", "How does Kotlin work?").forEach { assertFalse(it, ChatIntentClassifier.isActionRequest(it)) }
    }
    @Test fun explicitCommandsBecomeMissions() {
        listOf("Build the login screen", "Fix this Kotlin bug", "Run the unit tests", "Research local AI models", "Create a task tracker", "Hey ATLAS, verify the APK").forEach { assertTrue(it, ChatIntentClassifier.isActionRequest(it)) }
    }
    @Test fun hinglishCommandsAreRecognized() {
        assertTrue(ChatIntentClassifier.isActionRequest("Ye feature implement karo"))
        assertTrue(ChatIntentClassifier.isActionRequest("App ka basic UI banao"))
    }
}
