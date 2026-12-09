// Guards the thing that actually breaks a deploy: the module failing to load.
// It does not call Firebase; it only checks that index.js evaluates and exports
// request handlers, which catches syntax errors, bad requires and accidental
// top-level throws before `firebase deploy` does.
const test = require("node:test");
const assert = require("node:assert/strict");

test("index.js loads and exports request handlers", () => {
  const mod = require("./index.js");
  const exported = Object.keys(mod);
  assert.ok(exported.length > 0, "index.js must export at least one handler");
  for (const name of exported) {
    const handler = mod[name];
    // v2 handlers are callables; older ones are objects with a run method.
    assert.ok(
      typeof handler === "function" || typeof handler === "object",
      `${name} should be a firebase-functions handler`
    );
  }
});
