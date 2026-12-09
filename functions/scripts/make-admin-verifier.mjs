#!/usr/bin/env node
// Builds the PBKDF2 verifier for the Master Admin Token, to be stored in Secret Manager:
//
//   node scripts/make-admin-verifier.mjs            # paste the token, then Ctrl-D
//   firebase functions:secrets:set ADMIN_TOKEN_VERIFIER
//
// The verifier is what the server keeps. It cannot be turned back into the token, and the token
// itself is never stored anywhere. Re-run this only when the admin token changes.

import { createInterface } from "node:readline";
import { buildVerifier, normalizeAdminToken, DEFAULT_ITERATIONS } from "../adminAuth.js";

async function readToken() {
  if (process.stdin.isTTY) {
    process.stderr.write("Paste the Master Admin Token, then press Ctrl-D:\n");
  }
  const lines = [];
  const rl = createInterface({ input: process.stdin, crlfDelay: Infinity });
  for await (const line of rl) lines.push(line);
  return lines.join("\n");
}

const raw = await readToken();
const token = normalizeAdminToken(raw);
if (token.length < 8) {
  process.stderr.write("That does not look like the admin token (empty or too short).\n");
  process.exit(1);
}
process.stderr.write(
  `Normalized to ${token.length} characters. Iterations: ${DEFAULT_ITERATIONS}.\n` +
    "The line below is safe to store; the token itself is not.\n"
);
process.stdout.write(`${buildVerifier({ token, iterations: DEFAULT_ITERATIONS })}\n`);
