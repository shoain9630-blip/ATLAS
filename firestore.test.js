const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_atlas_01";
const BOB_UID = "bob_atlas_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function pastDate(msAgo = 2000) {
  return new Date(Date.now() - msAgo);
}

test("Unauthenticated user denied on all ATLAS CORE collections", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection(`users/${ALICE_UID}/chats`).get());
  await assertFails(db.collection(`users/${ALICE_UID}/memories`).get());
  await assertFails(db.collection(`users/${ALICE_UID}/providers`).get());
  await assertFails(db.collection(`users/${ALICE_UID}/auditLogs`).get());
  await assertFails(
    db.doc(`users/${ALICE_UID}/profile/main`).set({
      userId: ALICE_UID,
      displayName: "Intruder",
      preferredModel: "gemini-4-hydrogen",
      fallbackModel: "gemini-3.5-flash-lite",
      themeMode: "DARK",
      language: "en",
      voiceEnabled: true,
      wakeWordLabel: "Hey ATLAS",
      role: "operator",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("Cross-user isolation: Bob cannot read or write Alice's workspace", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = pastDate(5000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/chats/chat_1`).set({
      userId: ALICE_UID,
      title: "Architecture Spec",
      pinned: false,
      archived: false,
      activeModel: "gemini-4-hydrogen",
      activeAgent: "QUEEN AI",
      messageCount: 1,
      lastMessagePreview: "Analyze system architecture",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(bobDb.doc(`users/${ALICE_UID}/chats/chat_1`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/chats`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/chats/chat_1`).update({
      title: "Hijacked",
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(bobDb.doc(`users/${ALICE_UID}/chats/chat_1`).delete());
});

test("Owner profile CRUD rejects self-assigned admin role and shadow keys", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = pastDate(5000);

  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/profile/main`).set({
      userId: ALICE_UID,
      displayName: "Alice",
      preferredModel: "gemini-4-hydrogen",
      fallbackModel: "gemini-3.5-flash-lite",
      themeMode: "DARK",
      language: "en",
      voiceEnabled: true,
      wakeWordLabel: "Hey ATLAS",
      role: "admin",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/profile/main`).set({
      userId: ALICE_UID,
      displayName: "Alice",
      bio: "Systems architect",
      preferredModel: "gemini-4-hydrogen",
      fallbackModel: "gemini-3.5-flash-lite",
      themeMode: "DARK",
      language: "en",
      voiceEnabled: true,
      wakeWordLabel: "Hey ATLAS",
      role: "operator",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/profile/main`).update({
      displayName: "Alice M.",
      updatedAt: pastDate(1000),
    })
  );

  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/profile/main`).update({
      role: "admin",
      updatedAt: pastDate(500),
    })
  );

  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/profile/main`).update({
      isVerified: true,
      updatedAt: pastDate(500),
    })
  );
});

test("Chat sessions, messages, and @DocumentId rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = pastDate(6000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/chats/c1`).set({
      userId: ALICE_UID,
      title: "Mission Brief",
      pinned: true,
      archived: false,
      activeModel: "gemini-4-hydrogen",
      activeAgent: "QUEEN AI",
      messageCount: 1,
      lastMessagePreview: "Plan Android architecture",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject forbidden `id` field
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/chats/c2`).set({
      id: "c2",
      userId: ALICE_UID,
      title: "Bad ID",
      pinned: false,
      archived: false,
      activeModel: "gemini-4-hydrogen",
      activeAgent: "QUEEN AI",
      messageCount: 0,
      lastMessagePreview: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Message create & partial update
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/chats/c1/messages/m1`).set({
      userId: ALICE_UID,
      role: "assistant",
      content: "Execution plan initialized.",
      modelUsed: "gemini-4-hydrogen",
      agentUsed: "QUEEN AI",
      fallbackUsed: false,
      planSummary: "1. Analyze 2. Synthesize 3. Verify",
      verificationStatus: "VERIFIED",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/chats/c1/messages/m1`).update({
      content: "Execution plan updated.",
      updatedAt: pastDate(500),
    })
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/chats/c1/messages/m2`).set({
      userId: ALICE_UID,
      role: "user",
      content: "Future message",
      modelUsed: "gemini-4-hydrogen",
      agentUsed: "QUEEN AI",
      fallbackUsed: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Memories, Missions, Agents, Providers, Automations, Projects, Devices & Append-only AuditLogs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = pastDate(4000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/memories/mem_1`).set({
      userId: ALICE_UID,
      category: "PROJECT",
      title: "ATLAS Palette",
      content: "Dark charcoal obsidian with cyan accent; avoid purple.",
      tags: ["design", "palette"],
      importance: 9,
      relationLinks: ["mem_2"],
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/missions/mis_1`).set({
      userId: ALICE_UID,
      title: "Audit API Routing",
      goal: "Verify fallback and timeout handling.",
      status: "ACTIVE",
      assignedAgents: ["QUEEN AI", "Security Agent"],
      stepsSummary: "1. Inspect adapters 2. Validate failover",
      progress: 45,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/agents/ag_1`).set({
      userId: ALICE_UID,
      name: "Security Agent",
      category: "DEVELOPMENT",
      roleDescription: "Enforces zero-trust and least privilege.",
      systemPrompt: "Audit code for secret leaks and unsafe defaults.",
      preferredModel: "gemini-4-hydrogen",
      priority: 10,
      enabled: true,
      customAgent: false,
      lastStatus: "READY",
      runCount: 3,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Provider config contains ZERO API key fields
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/providers/prov_1`).set({
      userId: ALICE_UID,
      name: "Local Qwen3 Server",
      providerType: "LOCAL_SERVER",
      baseUrl: "http://127.0.0.1:11434/v1",
      modelId: "qwen3:8b",
      capability: "Coding & Reasoning",
      status: "CONFIGURED",
      defaultProvider: false,
      fallbackProvider: false,
      enabled: true,
      lastLatencyMs: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject storing an apiKey field in Firestore provider document
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/providers/prov_bad`).set({
      userId: ALICE_UID,
      name: "Bad Provider",
      providerType: "OPENAI_COMPAT",
      baseUrl: "https://example.com",
      modelId: "model",
      capability: "General",
      status: "CONFIGURED",
      defaultProvider: false,
      fallbackProvider: false,
      enabled: true,
      lastLatencyMs: 0,
      apiKey: "sk-secret",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/automations/auto_1`).set({
      userId: ALICE_UID,
      name: "Daily Status Digest",
      triggerType: "SCHEDULED",
      scheduleExpression: "0 9 * * *",
      naturalLanguagePrompt: "Summarize pending missions.",
      workflowSteps: "1. Read missions 2. Summarize via QUEEN",
      enabled: true,
      requireApproval: true,
      lastRunStatus: "READY",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/projects/proj_1`).set({
      userId: ALICE_UID,
      name: "ATLAS Core Mobile",
      description: "Native Kotlin Jetpack Compose companion",
      stack: "Kotlin / Compose / Firebase",
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/devices/dev_1`).set({
      userId: ALICE_UID,
      deviceName: "Pixel Companion",
      platform: "ANDROID",
      status: "CONNECTED",
      capabilities: "Chat, Voice, Camera Picker, Keystore Vault",
      lastSeenAt: now,
      createdAt: now,
    })
  );

  // Audit logs are append-only: update must fail
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/auditLogs/log_1`).set({
      userId: ALICE_UID,
      category: "SECURITY",
      severity: "INFO",
      title: "Vault Initialized",
      detail: "Android Keystore AES-256-GCM key active.",
      status: "OPERATIONAL",
      createdAt: now,
    })
  );

  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/auditLogs/log_1`).update({
      title: "Tampered",
    })
  );
});

test("Agent Council tasks are owner-scoped and enforce lifecycle validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const taskRef = aliceDb.doc(`users/${ALICE_UID}/agentTasks/task_council_1`);
  const now = pastDate(1000);

  await assertSucceeds(taskRef.set({
    userId: ALICE_UID,
    title: "Review Android architecture",
    description: "Inspect the module boundaries and report risks.",
    agentId: "ag_council_001",
    status: "QUEUED",
    priority: 7,
    ownerId: "QUEEN",
    dependencies: [],
    resourceKeys: ["android-project"],
    result: "",
    verificationStatus: "NOT_RUN",
    verificationSummary: "",
    latencyMs: 0,
    attempt: 0,
    createdAt: now,
    updatedAt: now,
  }));

  await assertSucceeds(taskRef.update({ status: "RUNNING", updatedAt: pastDate(500) }));
  await assertFails(taskRef.update({ status: "UNKNOWN", updatedAt: pastDate(250) }));
  await assertFails(bobDb.doc(`users/${ALICE_UID}/agentTasks/task_council_1`).get());
});

test("Agent Council messages are append-only and owner-scoped", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const messageRef = aliceDb.doc(`users/${ALICE_UID}/agentMessages/msg_council_1`);

  await assertSucceeds(messageRef.set({
    userId: ALICE_UID,
    taskId: "task_council_1",
    fromAgentId: "ag_council_001",
    toAgentId: "QUEEN",
    body: "Research result is ready for review.",
    messageType: "HANDOFF",
    createdAt: pastDate(1000),
  }));

  await assertSucceeds(messageRef.get());
  await assertFails(messageRef.update({ body: "Tampered handoff" }));
  await assertFails(bobDb.doc(`users/${ALICE_UID}/agentMessages/msg_council_1`).get());
});

test("Agent Council memories remain owner-scoped and agent-key immutable", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const memoryRef = aliceDb.doc(`users/${ALICE_UID}/agentMemories/mem_council_1`);
  const createdAt = pastDate(1000);

  await assertSucceeds(memoryRef.set({
    userId: ALICE_UID,
    agentId: "ag_council_001",
    memoryKey: "last_task_summary",
    content: "Reviewed the Android architecture.",
    createdAt,
    updatedAt: createdAt,
  }));

  await assertSucceeds(memoryRef.update({ content: "Reviewed architecture and security boundaries.", updatedAt: pastDate(500) }));
  await assertFails(memoryRef.update({ agentId: "ag_council_002", updatedAt: pastDate(250) }));
  await assertFails(bobDb.doc(`users/${ALICE_UID}/agentMemories/mem_council_1`).get());
});

test("Agent Council version snapshots are immutable and owner-scoped", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const versionRef = aliceDb.doc(`users/${ALICE_UID}/agentVersions/ver_ag_council_001_v1`);

  await assertSucceeds(versionRef.set({
    userId: ALICE_UID,
    agentId: "ag_council_001",
    version: 1,
    name: "Web Researcher",
    roleDescription: "Research and synthesize public information.",
    systemPrompt: "You are the ATLAS Web Researcher.",
    preferredModel: "configured-default",
    published: true,
    createdAt: pastDate(1000),
  }));

  await assertSucceeds(versionRef.get());
  await assertFails(versionRef.update({ name: "Changed without version bump" }));
  await assertFails(bobDb.doc(`users/${ALICE_UID}/agentVersions/ver_ag_council_001_v1`).get());
});

