const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_qa";
const BOB_UID = "bob_qa";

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

test("Unauthenticated users cannot read or write FDA 483 records or compliance notes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("fda_483_records").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("fda_483_records")
      .doc("483-001")
      .set({
        userId: ALICE_UID,
        obsNumber: "483-001",
        year: 2025,
        company: "Sun Pharma",
        category: "Data Integrity",
        title: "Data Integrity - Records",
        citation: "21 CFR 211.188",
        summary: "Missing audit trail review for chromatographic data.",
        createdAt: now,
        updatedAt: now,
      })
  );
});

test("Owner can create, list, update, and delete valid 483 records", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("fda_483_records")
      .doc("483-001")
      .set({
        userId: ALICE_UID,
        obsNumber: "483-001",
        year: 2025,
        company: "Sun Pharma",
        category: "Data Integrity",
        title: "Data Integrity",
        citation: "21 CFR 211.68",
        summary: "Electronic audit trails were not enabled on standalone balances.",
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("fda_483_records").get()
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("fda_483_records")
      .doc("483-001")
      .update({
        summary: "Electronic audit trails were not enabled or reviewed.",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("fda_483_records")
      .doc("483-001")
      .update({
        createdAt: new Date(Date.now() - 500),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("fda_483_records")
      .doc("483-001")
      .delete()
  );
});

test("Cross-user access is denied and valid compliance notes work for owner", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("compliance_notes")
      .doc("note_1")
      .set({
        userId: ALICE_UID,
        noteType: "QA",
        title: "Data Integrity Requirements",
        body: "Data integrity ensures accuracy and reliability throughout the lifecycle.",
        reference: "FDA, Data Integrity (Q&A), 2018, Q3, p.12",
        createdAt: now,
        updatedAt: now,
      })
  );

  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("compliance_notes")
      .doc("note_1")
      .get()
  );
});
