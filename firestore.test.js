const {
  initializeTestEnvironment,
  assertFails
} = require("@firebase/rules-unit-testing");
const { test, before, after } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort
    }
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

test("direct client access to all Firestore collections is strictly denied", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const authDb = testEnv.authenticatedContext("client-uid").firestore();

  await assertFails(unauthDb.collection("licenses").get());
  await assertFails(unauthDb.collection("licenses").doc("hash-1").set({ status: "active" }));
  await assertFails(unauthDb.collection("app_config").doc("support").get());
  await assertFails(unauthDb.collection("app_config").doc("support").set({ enabled: true }));
  await assertFails(unauthDb.collection("replay_nonces").doc("n1").set({ usedAt: 1 }));

  await assertFails(authDb.collection("licenses").get());
  await assertFails(authDb.collection("licenses").doc("hash-1").set({ status: "active" }));
  await assertFails(authDb.collection("app_config").doc("support").get());
  await assertFails(authDb.collection("app_config").doc("support").set({ enabled: true }));
});
