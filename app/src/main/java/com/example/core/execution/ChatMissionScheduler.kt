package com.example.core.execution

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.UUID

class ChatMissionScheduler(context: Context) {
    private val workManager = WorkManager.getInstance(context.applicationContext)
    fun enqueue(chatId: String, missionId: String, goal: String): UUID {
        val data = Data.Builder().putString(ChatMissionWorker.KEY_CHAT_ID, chatId)
            .putString(ChatMissionWorker.KEY_MISSION_ID, missionId)
            .putString(ChatMissionWorker.KEY_GOAL, goal.take(4000)).build()
        val request = OneTimeWorkRequestBuilder<ChatMissionWorker>().setInputData(data).build()
        workManager.enqueueUniqueWork("atlas-chat-mission-$missionId", ExistingWorkPolicy.KEEP, request)
        return request.id
    }
}
