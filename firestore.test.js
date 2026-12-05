const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_mirror_123";
const BOB_UID = "bob_mirror_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

function validProfilePayload(uid, ts = pastTime()) {
  return {
    userId: uid,
    displayName: "Alex Rivera",
    activePersonaName: "Grim - Shadow Guide",
    activeArchetype: "Shadow Mirror",
    evolutionStage: "Stage 1: Sarcastic Sentry",
    totalXp: 240,
    currentStreak: 4,
    reflectionsCount: 12,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validJournalPayload(uid, ts = pastTime()) {
  return {
    userId: uid,
    localId: 1,
    title: "Strategic Career Reflection",
    content: "Evaluating autonomy versus stability in Q3.",
    prompt: "Free Write",
    decisionTags: "Career, Growth",
    cognitivePattern: "First-Principles Synthesis",
    sentiment: "Reflective",
    insight: "Prioritize asymmetric upside over comfort.",
    clarityRating: 4,
    recordedAtMillis: Date.now() - 10000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validMoodPayload(uid, ts = pastTime()) {
  return {
    userId: uid,
    localId: 1,
    dateKey: "2026-12-05",
    moodLabel: "Energized",
    moodScore: 4,
    energyLevel: 5,
    emotionalNote: "Focused morning session",
    source: "CHECK_IN",
    recordedAtMillis: Date.now() - 10000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validMemoryPayload(uid, ts = pastTime()) {
  return {
    userId: uid,
    localId: 1,
    category: "STATED_PREFERENCE",
    title: "Prefers direct feedback",
    summary: "Responds best to concise, candid tradeoffs without fluff.",
    keywords: "feedback, candor, directness",
    emotionalValence: "Determined",
    importanceScore: 8,
    pinned: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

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

// --- 1. Unauthenticated Denials ---

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("journalEntries").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("moodLogs")
      .doc("mood_1")
      .set(validMoodPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("memories")
      .doc("mem_1")
      .set(validMemoryPayload(ALICE_UID))
  );
});

// --- 2. User Profile Ownership, Partial Updates & Security Bounds ---

test("Authenticated owner can create, read, partially update, and delete own profile; cannot list /users", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastTime(15000);

  // Listing /users must always fail (PII/multi-tenant isolation)
  await assertFails(aliceDb.collection("users").get());

  // Create valid profile
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID, created))
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Partial update preserves immutable userId & createdAt
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      totalXp: 350,
      currentStreak: 5,
      updatedAt: pastTime(1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastTime(500),
      updatedAt: pastTime(500),
    })
  );

  // Reject shadow/ghost field injection
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastTime(500),
    })
  );

  // Reject future timestamp tampering
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      totalXp: 400,
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

// --- 3. Journal Entries Subcollection Parity & Security ---

test("Owner can CRUD and list journalEntries; invalid payloads and @DocumentId id key are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const entriesRef = aliceDb.collection("users").doc(ALICE_UID).collection("journalEntries");
  const created = pastTime(15000);

  // Empty subcollection list query succeeds (no existing() inspection on list)
  await assertSucceeds(entriesRef.orderBy("recordedAtMillis", "desc").get());

  // Create valid journal entry
  await assertSucceeds(entriesRef.doc("entry_1").set(validJournalPayload(ALICE_UID, created)));
  await assertSucceeds(entriesRef.doc("entry_1").get());
  await assertSucceeds(entriesRef.orderBy("recordedAtMillis", "desc").get());

  // Partial update
  await assertSucceeds(
    entriesRef.doc("entry_1").update({
      insight: "Updated Gemini synthesis insight.",
      clarityRating: 5,
      updatedAt: pastTime(1000),
    })
  );

  // Reject extra @DocumentId 'id' field on create
  await assertFails(
    entriesRef.doc("entry_2").set({
      id: "entry_2",
      ...validJournalPayload(ALICE_UID, created),
    })
  );

  // Reject out-of-range clarityRating
  await assertFails(
    entriesRef.doc("entry_3").set({
      ...validJournalPayload(ALICE_UID, created),
      clarityRating: 9,
    })
  );

  // Reject empty content
  await assertFails(
    entriesRef.doc("entry_4").set({
      ...validJournalPayload(ALICE_UID, created),
      content: "",
    })
  );

  await assertSucceeds(entriesRef.doc("entry_1").delete());
});

// --- 4. Mood Logs & Persona Memories Subcollections ---

test("Owner can CRUD and list moodLogs and memories; enum and bounds violations are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const moodsRef = aliceDb.collection("users").doc(ALICE_UID).collection("moodLogs");
  const memoriesRef = aliceDb.collection("users").doc(ALICE_UID).collection("memories");
  const created = pastTime(12000);

  // Valid mood log create, list, update
  await assertSucceeds(moodsRef.doc("mood_1").set(validMoodPayload(ALICE_UID, created)));
  await assertSucceeds(moodsRef.orderBy("recordedAtMillis", "desc").get());
  await assertSucceeds(
    moodsRef.doc("mood_1").update({
      moodScore: 5,
      emotionalNote: "Even better after reflection",
      updatedAt: pastTime(1000),
    })
  );

  // Invalid mood source enum rejected
  await assertFails(
    moodsRef.doc("mood_bad").set({
      ...validMoodPayload(ALICE_UID, created),
      source: "UNKNOWN_SOURCE",
    })
  );

  // Valid memory create, list, update
  await assertSucceeds(memoriesRef.doc("mem_1").set(validMemoryPayload(ALICE_UID, created)));
  await assertSucceeds(memoriesRef.get());
  await assertSucceeds(
    memoriesRef.doc("mem_1").update({
      pinned: false,
      importanceScore: 9,
      updatedAt: pastTime(1000),
    })
  );

  // Invalid memory category enum rejected
  await assertFails(
    memoriesRef.doc("mem_bad").set({
      ...validMemoryPayload(ALICE_UID, created),
      category: "INVALID_CATEGORY",
    })
  );

  // Invalid importance score > 10 rejected
  await assertFails(
    memoriesRef.doc("mem_bad2").set({
      ...validMemoryPayload(ALICE_UID, created),
      importanceScore: 99,
    })
  );
});

// --- 5. Strict Cross-User Isolation ---

test("Cross-user access is strictly denied across profile and all subcollections", async () => {
  const created = pastTime(20000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(BOB_UID).set(validProfilePayload(BOB_UID, created));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("journalEntries")
      .doc("bob_entry_1")
      .set(validJournalPayload(BOB_UID, created));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("moodLogs")
      .doc("bob_mood_1")
      .set(validMoodPayload(BOB_UID, created));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("memories")
      .doc("bob_mem_1")
      .set(validMemoryPayload(BOB_UID, created));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Alice cannot read, list, update, or delete Bob's data
  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).update({
      displayName: "Hijacked",
      updatedAt: pastTime(1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("journalEntries").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("journalEntries")
      .doc("bob_entry_1")
      .get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("moodLogs")
      .doc("bob_mood_1")
      .delete()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("memories")
      .doc("bob_mem_1")
      .get()
  );

  // Alice cannot spoof Bob's userId inside Alice's own subcollection
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("journalEntries")
      .doc("spoof_1")
      .set(validJournalPayload(BOB_UID, created))
  );
});
