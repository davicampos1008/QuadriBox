const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_quadribox_123";
const BOB_UID = "bob_quadribox_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validComicPayload(uid, overrides = {}) {
  const nowPast = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Batman #01",
    seriesName: "Batman",
    folderName: "Batman",
    folderPath: "Batman",
    author: "DC Comics",
    format: "CBZ",
    volumeNumber: 1,
    remoteUrl: "https://drive.google.com/uc?export=download&id=abc123",
    thumbnailUrl: "https://example.com/cover.jpg",
    sourceLabel: "Google Drive",
    driveAccountEmail: "alice@example.com",
    driveAuthRequired: false,
    compressedBundle: false,
    fileSizeBytes: 24500000,
    totalPages: 32,
    currentPage: 5,
    completed: false,
    favorite: true,
    bookmarks: "5,12",
    readingMode: "LTR",
    lastReadAtMs: Date.now() - 1000,
    createdAt: nowPast,
    updatedAt: nowPast,
    ...overrides,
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

test("Unauthenticated user: cannot read or write profiles or comics", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("comics").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .set(validComicPayload(ALICE_UID))
  );
});

test("Owner: can create, update, list, and delete own profile and comics", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  // Create user profile
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Leitora",
      email: "alice@example.com",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Update user profile (preserves userId and createdAt)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice HQ",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Create comic mirroring Kotlin CloudComic payload (no @DocumentId `id` key)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .set(validComicPayload(ALICE_UID, { createdAt: created, updatedAt: created }))
  );

  // List own comics subcollection (matches Kotlin observeUserComics)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("comics").get()
  );

  // Partial progress update (preserves createdAt and userId)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .update({
        currentPage: 18,
        bookmarks: "5,12,18",
        completed: false,
        lastReadAtMs: Date.now(),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Delete own comic
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .delete()
  );
});

test("Cross-user isolation: Bob cannot read, list, write, or delete Alice's data", async () => {
  const created = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      createdAt: created,
      updatedAt: created,
    });
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .set(validComicPayload(ALICE_UID, { createdAt: created, updatedAt: created }));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("comics").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .update({ currentPage: 99, updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_batman_01")
      .delete()
  );
});

test("Schema & Red Team bounds: rejects ghost fields, id field, future timestamps, invalid format, and immutable mutation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  // Reject ghost field (Shadow Update)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_ghost_1")
      .set(validComicPayload(ALICE_UID, { isAdmin: true }))
  );

  // Reject explicit `id` field (conflicts with @DocumentId)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_with_id")
      .set(validComicPayload(ALICE_UID, { id: "c_with_id" }))
  );

  // Reject tampered future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_future")
      .set(
        validComicPayload(ALICE_UID, {
          createdAt: new Date(Date.now() + 60000),
          updatedAt: new Date(Date.now() + 60000),
        })
      )
  );

  // Reject invalid format
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_badfmt")
      .set(validComicPayload(ALICE_UID, { format: "EXE" }))
  );

  // Create valid doc then reject createdAt mutation
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_immut")
      .set(validComicPayload(ALICE_UID, { createdAt: created, updatedAt: created }))
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_immut")
      .update({
        createdAt: new Date(Date.now() - 1000),
        updatedAt: new Date(Date.now() - 1000),
      })
  );
});

test("Cross-device lock & password sync: owner can sync hiddenPasswordHash, hidden state, and deep nested folderPath; invalid types rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const sampleHash =
    "0123456789abcdef0123456789abcdef:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      hiddenPasswordHash: sampleHash,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Change password hash on user profile
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hiddenPasswordHash:
        "fedcba9876543210fedcba9876543210:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot modify Alice's password hash
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      hiddenPasswordHash: sampleHash,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Create comic with deep nested folderPath and hidden: false
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_marvel_spidey_01")
      .set(
        validComicPayload(ALICE_UID, {
          folderPath: "Marvel / Individual / Homem-Aranha",
          hidden: false,
          createdAt: created,
          updatedAt: created,
        })
      )
  );

  // Partial update to lock (hidden: true) and unlock (hidden: false) across devices
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_marvel_spidey_01")
      .update({
        hidden: true,
        updatedAt: new Date(Date.now() - 800),
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_marvel_spidey_01")
      .update({
        hidden: false,
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject non-boolean hidden value
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("comics")
      .doc("c_marvel_spidey_01")
      .update({
        hidden: "true",
        updatedAt: new Date(Date.now() - 400),
      })
  );

  // Reject oversized hiddenPasswordHash (> 200 chars)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hiddenPasswordHash: "a".repeat(250),
      updatedAt: new Date(Date.now() - 300),
    })
  );
});

