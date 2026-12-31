package com.example.core.data

import android.content.Context
import com.example.R
import com.example.core.model.*
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class AtlasFirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth get() = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Google Sign-In required before accessing cloud workspace.")
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private fun safeId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(12)}"

    private fun <T> observeCollection(
        collectionPath: String,
        queryBuilder: (String) -> Query,
        clazz: Class<T>
    ): Flow<List<T>> = flow {
        val uid = requireUserId()
        emitAll(
            queryBuilder(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, "users/$uid/$collectionPath")
                    }
                    throw error
                }
        )
    }

    fun observeProfile(): Flow<UserProfile?> = flow {
        val uid = requireUserId()
        emitAll(
            userDoc(uid).collection("profile").document("main")
                .snapshots()
                .map { snap ->
                    if (snap.exists()) snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, "users/$uid/profile/main")
                    }
                    throw error
                }
        )
    }

    fun observeChats(): Flow<List<ChatSession>> = observeCollection(
        "chats",
        { uid -> userDoc(uid).collection("chats").orderBy("updatedAt", Query.Direction.DESCENDING) },
        ChatSession::class.java
    )

    fun observeMessages(chatId: String): Flow<List<ChatMessage>> = observeCollection(
        "chats/$chatId/messages",
        { uid ->
            userDoc(uid).collection("chats").document(chatId)
                .collection("messages").orderBy("createdAt", Query.Direction.ASCENDING)
        },
        ChatMessage::class.java
    )

    fun observeMemories(): Flow<List<MemoryRecord>> = observeCollection(
        "memories",
        { uid -> userDoc(uid).collection("memories").orderBy("updatedAt", Query.Direction.DESCENDING) },
        MemoryRecord::class.java
    )

    fun observeMissions(): Flow<List<MissionRecord>> = observeCollection(
        "missions",
        { uid -> userDoc(uid).collection("missions").orderBy("updatedAt", Query.Direction.DESCENDING) },
        MissionRecord::class.java
    )

    fun observeAgentTasks(): Flow<List<AgentTaskRecord>> = observeCollection(
        "agentTasks",
        { uid -> userDoc(uid).collection("agentTasks").orderBy("updatedAt", Query.Direction.DESCENDING).limit(200) },
        AgentTaskRecord::class.java
    )

    fun observeAgentVersions(): Flow<List<AgentVersionRecord>> = observeCollection(
        "agentVersions",
        { uid -> userDoc(uid).collection("agentVersions").orderBy("createdAt", Query.Direction.DESCENDING).limit(500) },
        AgentVersionRecord::class.java
    )

    fun observeAgentMessages(): Flow<List<AgentMessageRecord>> = observeCollection(
        "agentMessages",
        { uid -> userDoc(uid).collection("agentMessages").orderBy("createdAt", Query.Direction.DESCENDING).limit(100) },
        AgentMessageRecord::class.java
    )

    fun observeAgentMemories(): Flow<List<AgentMemoryRecord>> = observeCollection(
        "agentMemories",
        { uid -> userDoc(uid).collection("agentMemories").orderBy("updatedAt", Query.Direction.DESCENDING).limit(300) },
        AgentMemoryRecord::class.java
    )

    fun observeAgents(): Flow<List<AgentDefinition>> = observeCollection(
        "agents",
        { uid -> userDoc(uid).collection("agents").orderBy("priority", Query.Direction.DESCENDING) },
        AgentDefinition::class.java
    )

    fun observeProviders(): Flow<List<ProviderConfig>> = observeCollection(
        "providers",
        { uid -> userDoc(uid).collection("providers") },
        ProviderConfig::class.java
    )

    fun observeAutomations(): Flow<List<AutomationWorkflow>> = observeCollection(
        "automations",
        { uid -> userDoc(uid).collection("automations").orderBy("updatedAt", Query.Direction.DESCENDING) },
        AutomationWorkflow::class.java
    )

    fun observeProjects(): Flow<List<ProjectRecord>> = observeCollection(
        "projects",
        { uid -> userDoc(uid).collection("projects").orderBy("updatedAt", Query.Direction.DESCENDING) },
        ProjectRecord::class.java
    )

    fun observeAuditLogs(): Flow<List<AuditLog>> = observeCollection(
        "auditLogs",
        { uid -> userDoc(uid).collection("auditLogs").orderBy("createdAt", Query.Direction.DESCENDING).limit(120) },
        AuditLog::class.java
    )

    fun observeDevices(): Flow<List<ConnectedDevice>> = observeCollection(
        "devices",
        { uid -> userDoc(uid).collection("devices") },
        ConnectedDevice::class.java
    )

    // --- Seeding default workspace safely once per user ---
    suspend fun ensureWorkspaceBootstrapped(defaultDisplayName: String): Result<Unit> {
        var path = "users/bootstrap"
        return try {
            val uid = requireUserId()
            val profileRef = userDoc(uid).collection("profile").document("main")
            path = profileRef.path
            if (!profileRef.get().await().exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to defaultDisplayName.take(100).ifBlank { "Operator" },
                    "bio" to "ATLAS CORE Operator",
                    "preferredModel" to DefaultCatalog.MODEL_GEMINI_HYDROGEN,
                    "fallbackModel" to DefaultCatalog.MODEL_GEMINI_FLASH_LITE,
                    "themeMode" to "DARK",
                    "language" to "en",
                    "voiceEnabled" to true,
                    "wakeWordLabel" to "Hey ATLAS",
                    "role" to "operator",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                profileRef.set(payload).await()
            }

            // Backfill missing built-in council roles without overwriting user/custom agents.
            val agentsRef = userDoc(uid).collection("agents")
            val agentsSnap = agentsRef.get().await()
            val existingAgentIds = agentsSnap.documents.map { it.id }.toSet()
            val missingAgents = DefaultCatalog.seedAgents(uid).filterNot { it.id in existingAgentIds }
            if (missingAgents.isNotEmpty()) {
                val batch = db.batch()
                missingAgents.forEach { agent ->
                    val ref = agentsRef.document(agent.id)
                    batch.set(ref, mapOf(
                        "userId" to uid,
                        "name" to agent.name.take(100),
                        "category" to agent.category,
                        "roleDescription" to agent.roleDescription.take(1000),
                        "systemPrompt" to agent.systemPrompt.take(8000),
                        "preferredModel" to agent.preferredModel,
                        "priority" to agent.priority.coerceIn(1L, 10L),
                        "enabled" to agent.enabled,
                        "customAgent" to agent.customAgent,
                        "lastStatus" to agent.lastStatus,
                        "runCount" to agent.runCount,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }
                batch.commit().await()
            }

            // Persist immutable version-1 snapshots for the built-in marketplace catalogue.
            val versionsRef = userDoc(uid).collection("agentVersions")
            val versionsSnap = versionsRef.get().await()
            val existingVersionIds = versionsSnap.documents.map { it.id }.toSet()
            val missingVersions = DefaultCatalog.seedAgents(uid).filterNot { "ver_" + it.id + "_v1" in existingVersionIds }
            if (missingVersions.isNotEmpty()) {
                val batch = db.batch()
                missingVersions.forEach { agent ->
                    val versionRef = versionsRef.document("ver_" + agent.id + "_v1")
                    batch.set(versionRef, mapOf(
                        "userId" to uid,
                        "agentId" to agent.id.take(128),
                        "version" to 1L,
                        "name" to agent.name.take(100),
                        "roleDescription" to agent.roleDescription.take(1000),
                        "systemPrompt" to agent.systemPrompt.take(8000),
                        "preferredModel" to agent.preferredModel.take(128),
                        "published" to !agent.customAgent,
                        "createdAt" to FieldValue.serverTimestamp()
                    ))
                }
                batch.commit().await()
            }

            // Seed providers if empty
            val provSnap = userDoc(uid).collection("providers").limit(1).get().await()
            if (provSnap.isEmpty) {
                val batch = db.batch()
                DefaultCatalog.seedProviders(uid).forEach { p ->
                    val ref = userDoc(uid).collection("providers").document(p.id)
                    batch.set(ref, mapOf(
                        "userId" to uid,
                        "name" to p.name.take(120),
                        "providerType" to p.providerType,
                        "baseUrl" to p.baseUrl.take(500),
                        "modelId" to p.modelId.take(160),
                        "capability" to p.capability.take(120),
                        "status" to p.status,
                        "defaultProvider" to p.defaultProvider,
                        "fallbackProvider" to p.fallbackProvider,
                        "enabled" to p.enabled,
                        "lastLatencyMs" to 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ))
                }
                batch.commit().await()
            }

            // Register current Android device
            val devRef = userDoc(uid).collection("devices").document("android_primary")
            if (!devRef.get().await().exists()) {
                devRef.set(mapOf(
                    "userId" to uid,
                    "deviceName" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".take(120),
                    "platform" to "ANDROID",
                    "status" to "CONNECTED",
                    "capabilities" to "QUEEN AI, Keystore Vault, Photo Picker, Voice, WebView, Sandboxed Terminal",
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp()
                )).await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Profile ---
    suspend fun updateProfile(updates: Map<String, Any>): Result<Unit> {
        var path = "users/profile/main"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("profile").document("main")
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId")
                remove("role")
                remove("createdAt")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Chats & Messages ---
    suspend fun createChat(title: String, model: String, agent: String): Result<String> {
        var path = "users/chats"
        return try {
            val uid = requireUserId()
            val chatId = safeId("chat")
            val ref = userDoc(uid).collection("chats").document(chatId)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "title" to title.trim().take(200).ifBlank { "New Session" },
                "pinned" to false,
                "archived" to false,
                "activeModel" to model.take(120).ifBlank { DefaultCatalog.MODEL_GEMINI_HYDROGEN },
                "activeAgent" to agent.take(120).ifBlank { "QUEEN AI" },
                "messageCount" to 0L,
                "lastMessagePreview" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(chatId)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateChat(chatId: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/chats/$chatId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("chats").document(chatId)
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId"); remove("createdAt"); remove("id")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteChat(chatId: String): Result<Unit> {
        var path = "users/chats/$chatId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("chats").document(chatId)
            path = ref.path
            val msgs = ref.collection("messages").get().await()
            val batch = db.batch()
            msgs.documents.forEach { batch.delete(it.reference) }
            batch.delete(ref)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun addMessage(
        chatId: String,
        role: String,
        content: String,
        modelUsed: String,
        agentUsed: String,
        fallbackUsed: Boolean = false,
        attachmentSummary: String? = null,
        planSummary: String? = null,
        verificationStatus: String? = null
    ): Result<String> {
        var path = "users/chats/$chatId/messages"
        return try {
            val uid = requireUserId()
            val msgId = safeId("msg")
            val msgRef = userDoc(uid).collection("chats").document(chatId).collection("messages").document(msgId)
            val chatRef = userDoc(uid).collection("chats").document(chatId)
            path = msgRef.path
            val payload = mapOf(
                "userId" to uid,
                "role" to role,
                "content" to content.take(32000),
                "modelUsed" to modelUsed.take(120),
                "agentUsed" to agentUsed.take(120),
                "fallbackUsed" to fallbackUsed,
                "attachmentSummary" to attachmentSummary?.take(1000),
                "planSummary" to planSummary?.take(4000),
                "verificationStatus" to verificationStatus?.take(200),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            msgRef.set(payload).await()
            chatRef.update(mapOf(
                "messageCount" to FieldValue.increment(1),
                "lastMessagePreview" to content.replace('\n', ' ').take(180),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(msgId)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMessageContent(chatId: String, messageId: String, content: String): Result<Unit> {
        var path = "users/chats/$chatId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("chats").document(chatId).collection("messages").document(messageId)
            path = ref.path
            ref.update(mapOf("content" to content.take(32000), "updatedAt" to FieldValue.serverTimestamp())).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Memories ---
    suspend fun saveMemory(memory: MemoryRecord): Result<String> {
        var path = "users/memories"
        return try {
            val uid = requireUserId()
            val docId = memory.id.ifBlank { safeId("mem") }
            val ref = userDoc(uid).collection("memories").document(docId)
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "category" to memory.category,
                "title" to memory.title.trim().take(200).ifBlank { "Memory Entry" },
                "content" to memory.content.trim().take(8000),
                "tags" to memory.tags.take(10),
                "importance" to memory.importance.coerceIn(1L, 10L),
                "sourceChatId" to memory.sourceChatId.take(128).ifBlank { null },
                "relationLinks" to memory.relationLinks.take(10),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(docId)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteDoc(collection: String, docId: String): Result<Unit> {
        var path = "users/$collection/$docId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection(collection).document(docId)
            path = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Missions ---
    suspend fun saveMission(mission: MissionRecord): Result<String> {
        var path = "users/missions"
        return try {
            val uid = requireUserId()
            val id = mission.id.ifBlank { safeId("mis") }
            val ref = userDoc(uid).collection("missions").document(id)
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "title" to mission.title.trim().take(200).ifBlank { "Untitled Mission" },
                "goal" to mission.goal.trim().take(4000),
                "status" to mission.status,
                "assignedAgents" to mission.assignedAgents.take(10),
                "stepsSummary" to mission.stepsSummary.take(8000),
                "progress" to mission.progress.coerceIn(0L, 100L),
                "errorReport" to mission.errorReport.take(4000).ifBlank { null },
                "executionSnapshotJson" to mission.executionSnapshotJson.take(100_000).ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMission(id: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/missions/$id"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("missions").document(id)
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId"); remove("createdAt"); remove("id")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Agent Council task, communication and isolated memory persistence ---
    suspend fun saveAgentTask(task: AgentTaskRecord): Result<String> {
        var path = "users/agentTasks"
        return try {
            val uid = requireUserId()
            val id = task.id.ifBlank { safeId("task") }
            val ref = userDoc(uid).collection("agentTasks").document(id)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "title" to task.title.trim().take(200),
                "description" to task.description.trim().take(5000),
                "agentId" to task.agentId.take(128),
                "status" to task.status,
                "priority" to task.priority.coerceIn(1L, 10L),
                "ownerId" to task.ownerId.take(128),
                "dependencies" to task.dependencies.take(20),
                "resourceKeys" to task.resourceKeys.take(20),
                "result" to task.result.take(12000),
                "verificationStatus" to task.verificationStatus.take(40),
                "verificationSummary" to task.verificationSummary.take(2000),
                "latencyMs" to task.latencyMs.coerceAtLeast(0L),
                "attempt" to task.attempt.coerceAtLeast(0L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateAgentTask(id: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/agentTasks/$id"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("agentTasks").document(id)
            path = ref.path
            val allowed = setOf("status", "ownerId", "result", "verificationStatus", "verificationSummary", "latencyMs", "attempt", "priority")
            val safe = updates.filterKeys { it in allowed }.toMutableMap()
            safe["updatedAt"] = FieldValue.serverTimestamp()
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAgentVersion(version: AgentVersionRecord): Result<String> {
        var path = "users/agentVersions"
        return try {
            val uid = requireUserId()
            val id = "ver_" + version.agentId.take(100) + "_v" + version.version
            val ref = userDoc(uid).collection("agentVersions").document(id)
            path = ref.path
            if (!ref.get().await().exists()) {
                ref.set(mapOf(
                    "userId" to uid,
                    "agentId" to version.agentId.take(128),
                    "version" to version.version.coerceAtLeast(1L),
                    "name" to version.name.take(100),
                    "roleDescription" to version.roleDescription.take(1000),
                    "systemPrompt" to version.systemPrompt.take(8000),
                    "preferredModel" to version.preferredModel.take(128),
                    "published" to version.published,
                    "createdAt" to FieldValue.serverTimestamp()
                )).await()
            }
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAgentMessage(message: AgentMessageRecord): Result<String> {
        var path = "users/agentMessages"
        return try {
            val uid = requireUserId()
            val id = message.id.ifBlank { safeId("msg") }
            val ref = userDoc(uid).collection("agentMessages").document(id)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "taskId" to message.taskId.take(128),
                "fromAgentId" to message.fromAgentId.take(128),
                "toAgentId" to message.toAgentId.take(128),
                "body" to message.body.take(4000),
                "messageType" to message.messageType.take(40),
                "createdAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAgentMemory(memory: AgentMemoryRecord): Result<String> {
        var path = "users/agentMemories"
        return try {
            val uid = requireUserId()
            val id = memory.id.ifBlank { "mem_" + memory.agentId.take(60) + "_" + memory.memoryKey.hashCode().toUInt().toString(16) }
            val ref = userDoc(uid).collection("agentMemories").document(id)
            path = ref.path
            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "agentId" to memory.agentId.take(128),
                "memoryKey" to memory.memoryKey.take(120),
                "content" to memory.content.take(8000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!ref.get().await().exists()) payload["createdAt"] = FieldValue.serverTimestamp()
            ref.set(payload, com.google.firebase.firestore.SetOptions.merge()).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Agents ---
    suspend fun saveAgent(agent: AgentDefinition): Result<String> {
        var path = "users/agents"
        return try {
            val uid = requireUserId()
            val id = agent.id.ifBlank { safeId("ag") }
            val ref = userDoc(uid).collection("agents").document(id)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "name" to agent.name.trim().take(100),
                "category" to agent.category,
                "roleDescription" to agent.roleDescription.trim().take(1000),
                "systemPrompt" to agent.systemPrompt.trim().take(8000),
                "preferredModel" to agent.preferredModel.take(120),
                "priority" to agent.priority.coerceIn(1L, 10L),
                "enabled" to agent.enabled,
                "customAgent" to agent.customAgent,
                "lastStatus" to agent.lastStatus.take(120),
                "runCount" to agent.runCount.coerceAtLeast(0L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateAgent(id: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/agents/$id"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("agents").document(id)
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId"); remove("createdAt"); remove("id")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Providers (ZERO API keys stored here!) ---
    suspend fun saveProvider(provider: ProviderConfig): Result<String> {
        var path = "users/providers"
        return try {
            val uid = requireUserId()
            val id = provider.id.ifBlank { safeId("prov") }
            val ref = userDoc(uid).collection("providers").document(id)
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "name" to provider.name.trim().take(120),
                "providerType" to provider.providerType,
                "baseUrl" to provider.baseUrl.trim().take(500),
                "modelId" to provider.modelId.trim().take(160),
                "capability" to provider.capability.trim().take(120),
                "status" to provider.status,
                "defaultProvider" to provider.defaultProvider,
                "fallbackProvider" to provider.fallbackProvider,
                "enabled" to provider.enabled,
                "lastLatencyMs" to provider.lastLatencyMs.coerceIn(0L, 600000L),
                "lastError" to provider.lastError.take(1000).ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProvider(id: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/providers/$id"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("providers").document(id)
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId"); remove("createdAt"); remove("id"); remove("apiKey")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Automations ---
    suspend fun saveAutomation(workflow: AutomationWorkflow): Result<String> {
        var path = "users/automations"
        return try {
            val uid = requireUserId()
            val id = workflow.id.ifBlank { safeId("auto") }
            val ref = userDoc(uid).collection("automations").document(id)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "name" to workflow.name.trim().take(160),
                "triggerType" to workflow.triggerType,
                "scheduleExpression" to workflow.scheduleExpression.take(120),
                "naturalLanguagePrompt" to workflow.naturalLanguagePrompt.take(4000),
                "workflowSteps" to workflow.workflowSteps.take(8000),
                "enabled" to workflow.enabled,
                "requireApproval" to workflow.requireApproval,
                "lastRunStatus" to workflow.lastRunStatus.take(200),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateAutomation(id: String, updates: Map<String, Any>): Result<Unit> {
        var path = "users/automations/$id"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("automations").document(id)
            path = ref.path
            val safe = updates.toMutableMap().apply {
                remove("userId"); remove("createdAt"); remove("id")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Projects ---
    suspend fun saveProject(project: ProjectRecord): Result<String> {
        var path = "users/projects"
        return try {
            val uid = requireUserId()
            val id = project.id.ifBlank { safeId("proj") }
            val ref = userDoc(uid).collection("projects").document(id)
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "name" to project.name.trim().take(160),
                "description" to project.description.trim().take(2000),
                "stack" to project.stack.trim().take(200),
                "repoUrl" to project.repoUrl.trim().take(500).ifBlank { null },
                "status" to project.status,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- Append-Only Audit Log ---
    suspend fun appendAuditLog(
        category: String,
        severity: String,
        title: String,
        detail: String,
        status: String
    ): Result<Unit> {
        var path = "users/auditLogs"
        return try {
            val uid = requireUserId()
            val id = safeId("log")
            val ref = userDoc(uid).collection("auditLogs").document(id)
            path = ref.path
            ref.set(mapOf(
                "userId" to uid,
                "category" to category,
                "severity" to severity,
                "title" to title.take(200),
                "detail" to detail.take(4000),
                "status" to status.take(80),
                "createdAt" to FieldValue.serverTimestamp()
            )).await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }
}
