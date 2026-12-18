const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated user cannot read or write user profiles or sessions", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      autoSpeakReplies: true,
      includeScreenContext: true,
      includeAccessibilityTree: true,
      totalSessions: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("sessions").get()
  );
});

test("Owner can create and partially update profile, while ghost fields and immutable mutations fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Pilot",
      autoSpeakReplies: true,
      includeScreenContext: true,
      includeAccessibilityTree: true,
      totalSessions: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      autoSpeakReplies: false,
      totalSessions: 1,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      autoSpeakReplies: true,
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Owner can create, list, update, and complete Skydive sessions; terminal COMPLETED locks updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const sessionsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("sessions");

  // Empty subcollection list must succeed
  await assertSucceeds(sessionsCol.get());

  await assertSucceeds(
    sessionsCol.doc("session_1").set({
      userId: ALICE_UID,
      title: "Screen + Voice Session",
      summary: "Checked travel itinerary",
      mode: "SCREEN_AND_VOICE",
      durationSeconds: 45,
      promptCount: 2,
      status: "ACTIVE",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Update while ACTIVE succeeds
  await assertSucceeds(
    sessionsCol.doc("session_1").update({
      durationSeconds: 120,
      promptCount: 4,
      status: "COMPLETED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Subsequent update after COMPLETED must fail (terminal state locking)
  await assertFails(
    sessionsCol.doc("session_1").update({
      promptCount: 5,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject @DocumentId `id` field in payload
  await assertFails(
    sessionsCol.doc("session_2").set({
      id: "session_2",
      userId: ALICE_UID,
      title: "Bad Payload",
      mode: "VOICE_ONLY",
      durationSeconds: 10,
      promptCount: 1,
      status: "ACTIVE",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject durationSeconds > 600 (10-minute cap)
  await assertFails(
    sessionsCol.doc("session_3").set({
      userId: ALICE_UID,
      title: "Overtime Session",
      mode: "VOICE_ONLY",
      durationSeconds: 999,
      promptCount: 1,
      status: "ACTIVE",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Cross-user isolation blocks Bob from accessing or mutating Alice's profile or sessions", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const created = new Date(Date.now() - 10000);
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      autoSpeakReplies: true,
      includeScreenContext: true,
      includeAccessibilityTree: true,
      totalSessions: 1,
      createdAt: created,
      updatedAt: created,
    });
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("sessions")
      .doc("session_alice")
      .set({
        userId: ALICE_UID,
        title: "Private Jump",
        mode: "SCREEN_AND_VOICE",
        durationSeconds: 30,
        promptCount: 1,
        status: "ACTIVE",
        createdAt: created,
        updatedAt: created,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sessions").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sessions")
      .doc("session_alice")
      .delete()
  );
});
