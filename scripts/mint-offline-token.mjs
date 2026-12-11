#!/usr/bin/env node
// Mint a signed offline activation token for the offline edition.
//
// The private key never lives in this repository and never appears in the output. Point the script at
// a file holding the key, mint, and delete the file:
//
//   SMSF_OFFLINE_TOKEN_KEY=/path/to/offline-token-key.pem \
//     node scripts/mint-offline-token.mjs --kind user --days 30 --name pilot
//
// The public half of the same key is what the build carries (OFFLINE_TOKEN_PUBLIC_KEY). A token is
// only accepted by a build whose public key matches the private key that signed it.
//
// Format, matched exactly by app/src/main/java/com/example/security/OfflineToken.kt:
//   smsf1.<base64url(payload)>.<base64url(signature)>
// The payload is UTF-8 JSON {v,kind,deviceId,issuedAtMs,expiresAtMs,name}; the signature is
// SHA256withECDSA (DER) over those exact payload bytes. base64url, no padding, on both parts.

import { createPrivateKey, sign } from 'node:crypto';
import { readFileSync } from 'node:fs';

const PREFIX = 'smsf1';
const DAY_MS = 24 * 60 * 60 * 1000;

function usage(problem) {
  if (problem) console.error(`error: ${problem}`);
  console.error(
    [
      'usage: node scripts/mint-offline-token.mjs --kind <user|admin> [--days N] [--device-id ID] [--name NAME]',
      '',
      '  --kind       user opens the app; admin is the recovery door. Required.',
      '  --days       days from now until the token expires. Required for user tokens;',
      '               omit for an admin token that never expires (not used in practice:',
      '               see docs/offline-token-minting.md for the expiry we issue).',
      '  --device-id  value stored in the token. The current build does not check it,',
      '               so it is a label, not a lock. Default: pilot',
      '  --name       free-text label carried in the token. Default: empty',
      '',
      'The key is read from the file named by SMSF_OFFLINE_TOKEN_KEY (PEM, EC P-256).',
    ].join('\n')
  );
  process.exit(problem ? 2 : 0);
}

const args = process.argv.slice(2);
if (args.includes('--help') || args.includes('-h')) usage(null);

const options = { kind: '', days: null, deviceId: 'pilot', name: '' };
for (let i = 0; i < args.length; i += 1) {
  const flag = args[i];
  const value = args[i + 1];
  if (value === undefined) usage(`${flag} needs a value`);
  i += 1;
  if (flag === '--kind') options.kind = value;
  else if (flag === '--days') options.days = Number(value);
  else if (flag === '--device-id') options.deviceId = value;
  else if (flag === '--name') options.name = value;
  else usage(`unknown flag ${flag}`);
}

if (options.kind !== 'user' && options.kind !== 'admin') usage('--kind must be user or admin');
if (options.days !== null && !(Number.isFinite(options.days) && options.days > 0)) {
  usage('--days must be a positive number');
}
if (options.kind === 'user' && options.days === null) {
  // The app refuses a user token with no expiry, so refuse to make one.
  usage('--days is required for a user token');
}

const keyPath = process.env.SMSF_OFFLINE_TOKEN_KEY;
if (!keyPath) usage('SMSF_OFFLINE_TOKEN_KEY is not set');

let key;
try {
  key = createPrivateKey({ key: readFileSync(keyPath, 'utf8'), format: 'pem' });
} catch (error) {
  usage(`could not read a private key from ${keyPath}: ${error.message}`);
}
if (key.asymmetricKeyType !== 'ec') usage(`expected an EC key, got ${key.asymmetricKeyType}`);

const now = Date.now();
const expiresAtMs = options.days === null ? 0 : now + Math.round(options.days * DAY_MS);
const payload = Buffer.from(
  JSON.stringify({
    v: 1,
    kind: options.kind,
    deviceId: options.deviceId,
    issuedAtMs: now,
    expiresAtMs,
    name: options.name,
  }),
  'utf8'
);
const signature = sign('sha256', payload, key);
const b64 = (bytes) => Buffer.from(bytes).toString('base64url');
process.stdout.write(`${PREFIX}.${b64(payload)}.${b64(signature)}\n`);
