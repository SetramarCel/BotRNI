const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";
const ADMIN_UID = "admin_uid_003";
const ADMIN_EMAIL = "setramarcel63@gmail.com";
const VALID_HASH_1 = "36301ec974797920941e856d3c847f0cc6c19f25338a55cbf13de98b68ecc074";
const FAKE_HASH = "0".repeat(64);
const DEVICE_A = "android_dev_aaaa1111";
const DEVICE_B = "android_dev_bbbb2222";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or claim license codes", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("license_codes").doc(VALID_HASH_1).get());
  await assertFails(db.collection("license_codes").get());
  await assertFails(
    db.collection("license_codes").doc(VALID_HASH_1).set({
      boundDeviceId: DEVICE_A,
      boundUid: ALICE_UID,
      boundAt: new Date(Date.now() - 1000),
      status: "ACTIVE",
    })
  );
});

test("User A can atomically claim an unused valid code; User B cannot claim or read it", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  // Unused code read is allowed before claim
  await assertSucceeds(aliceDb.collection("license_codes").doc(VALID_HASH_1).get());

  // Atomic batch: claim license_codes + write users/{uid}
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("license_codes").doc(VALID_HASH_1), {
    boundDeviceId: DEVICE_A,
    boundUid: ALICE_UID,
    boundAt: now,
    status: "ACTIVE",
  });
  batch.set(aliceDb.collection("users").doc(ALICE_UID), {
    userId: ALICE_UID,
    codeHash: VALID_HASH_1,
    deviceId: DEVICE_A,
    unlockedAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batch.commit());

  // Same owner can re-read own claim & own user doc
  await assertSucceeds(aliceDb.collection("license_codes").doc(VALID_HASH_1).get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Bob cannot read, overwrite, or delete Alice's claimed code
  await assertFails(bobDb.collection("license_codes").doc(VALID_HASH_1).get());
  await assertFails(bobDb.collection("license_codes").get());
  await assertFails(
    bobDb.collection("license_codes").doc(VALID_HASH_1).set({
      boundDeviceId: DEVICE_B,
      boundUid: BOB_UID,
      boundAt: new Date(Date.now() - 500),
      status: "ACTIVE",
    })
  );
  await assertFails(bobDb.collection("license_codes").doc(VALID_HASH_1).delete());
});

test("Rejects fake unlisted code hashes, shadow fields, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    aliceDb.collection("license_codes").doc(FAKE_HASH).set({
      boundDeviceId: DEVICE_A,
      boundUid: ALICE_UID,
      boundAt: now,
      status: "ACTIVE",
    })
  );

  await assertFails(
    aliceDb.collection("license_codes").doc(VALID_HASH_1).set({
      boundDeviceId: DEVICE_A,
      boundUid: ALICE_UID,
      boundAt: now,
      status: "ACTIVE",
      extraField: true,
    })
  );

  await assertFails(
    aliceDb.collection("license_codes").doc(VALID_HASH_1).set({
      boundDeviceId: DEVICE_A,
      boundUid: ALICE_UID,
      boundAt: new Date(Date.now() + 60000),
      status: "ACTIVE",
    })
  );
});

test("Verified admin can list and reset claimed codes; spoofed unverified email cannot", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("license_codes").doc(VALID_HASH_1).set({
      boundDeviceId: DEVICE_A,
      boundUid: ALICE_UID,
      boundAt: new Date(Date.now() - 1000),
      status: "ACTIVE",
    })
  );

  await assertFails(spoofDb.collection("license_codes").get());
  await assertFails(spoofDb.collection("license_codes").doc(VALID_HASH_1).delete());

  await assertSucceeds(adminDb.collection("license_codes").get());
  await assertSucceeds(adminDb.collection("license_codes").doc(VALID_HASH_1).delete());
});
