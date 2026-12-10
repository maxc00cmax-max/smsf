# Licence issuance: runbook

Licence tokens are signed on the server. The app verifies them and cannot create them. This file
is the operator side: the two secrets, the one-time migration, the deploy order and how to check
it worked.

## What you need before starting

| | |
| --- | --- |
| Master Admin Token | the secret the admin types on the licence screen. It lives in the vault entry **`smsf master admin token`** (password field). Never paste it into a chat, a file or a commit. |
| Signing key | recovered from the old build by the script below; it goes straight into Secret Manager |
| Firebase CLI | `npm i -g firebase-tools`, then `firebase login` (or `firebase login:ci` and export `FIREBASE_TOKEN`) |
| Deploy rights | the deploy needs a Google account or service account with permission on the project. CI cannot deploy: it holds no Firebase credential. |

## Secrets

| Secret | What it is | Where it comes from |
| --- | --- | --- |
| `LICENSE_SIGNING_KEY` | ECDSA P-256 private key (PKCS8 PEM) that signs `HF1.` tokens | recovered once from the old build, see below |
| `ADMIN_TOKEN_VERIFIER` | PBKDF2-SHA256 verifier for the Master Admin Token | generated from the token, see below |
| `CHANNEL_SECRET_KEY` | AES key that protects Telegram bot tokens at rest | unchanged from the previous release |

Neither of the first two is ever written into the repository, the APK or a chat message.

## One-time migration: move the signing key out of the app

The key that signed licences until now is the one the app carried encrypted. Recover it once,
while the blob is still in git history, and put it in Secret Manager. Tokens already issued keep
verifying because the public half stays compiled into the app.

```bash
cd functions
git log --oneline | head            # any commit from before this release, e.g. main before the merge
node scripts/export-signing-key.mjs --from-git <that-sha> > /tmp/signing-key.pem
```

The script asks for the Master Admin Token on stdin, decrypts the blob, and **checks that the
recovered private key matches the public key compiled into the app**. If it does not match it
prints nothing and exits non-zero. Then:

```bash
firebase functions:secrets:set LICENSE_SIGNING_KEY < /tmp/signing-key.pem
shred -u /tmp/signing-key.pem
```

If the token is lost, the app's public key can still be replaced by generating a fresh keypair and
shipping a build that trusts the new public key, but every licence issued by the old key stops
verifying in that build. Recovering the existing key is the path that keeps continuity.

## One-time migration: admin login

```bash
cd functions
node scripts/make-admin-verifier.mjs        # paste the Master Admin Token, then Ctrl-D
firebase functions:secrets:set ADMIN_TOKEN_VERIFIER
```

The verifier cannot be turned back into the token. Re-run this only if the admin token changes.
The token is compared after normalisation (uppercase A-Z0-9, Arabic-Indic digits mapped, dashes
and spaces dropped), so it does not matter whether it is pasted with dashes.

## Deploy order

1. `firebase deploy --only functions` — the backend now signs tokens and accepts admin sessions.
   The old app keeps working: the legacy issue branch and the ECDSA request signature are still
   accepted.
2. Build and install the new APK on the admin phone.
3. Issue one licence from the new build and check the next section.

Rolling the app out first would leave the admin phone unable to sign in (its build asks for a
session the old backend does not serve), so the backend goes first.

## Checking it worked

Run these against the deployed backend with the Master Admin Token in a shell variable that you
clear afterwards (`unset ADMIN_TOKEN`). `BASE` is the deployed function URL, without a trailing
slash.

```bash
# 1. Admin login. A good answer is {"ok":true,"session":"...","expiresAtMs":...}.
SESSION=$(curl -s -X POST "$BASE/v1/admin/session" \
  -H 'content-type: application/json' \
  -d "{\"adminToken\":\"$ADMIN_TOKEN\"}" | jq -r '.session')
test -n "$SESSION" && echo "session ok"

# 2. Issue a licence for a test device. requestId makes the call safe to repeat.
curl -s -X POST "$BASE/v1/admin/license/issue" \
  -H "x-hisn-session: $SESSION" -H 'content-type: application/json' \
  -d '{"label":"فحص الإصدار","deviceBound":true,"targetDeviceId":"DEV-ABCD-EFGH-JKMN",
       "durationDays":30,"requestId":"manual-check-0001"}' | jq .
```

A good issue answer carries `"ok": true`, a `token` starting with `HF1.`, `tokenHash`, and an
`expiresAtMs` about 30 days out. Send the token through the checker, which verifies it against the
public key compiled into the app:

```bash
echo "$TOKEN" | node functions/scripts/check-issued-token.mjs
# {"valid":true,"issuedAt":"...","expiresAt":"...","deviceBound":true,"deviceHash":"..."}
```

Then the parts a phone exercises:

- **Activation:** entering that token on the matching phone activates it, and
  `POST /v1/license/status` with `{token, deviceId}` answers `active`. A token for a different
  device id answers `WrongDevice` in the app, which is the point of binding.
- **Revocation still bites:** `POST /v1/admin/license/revoke` with the `tokenHash`, then
  `POST /v1/license/status` answers `revoked`, and the shop's dashboard shows the revoked verdict
  after the next heartbeat.
- **Idempotency:** repeat the exact issue call from step 2 with the same `requestId`. A good answer
  is `"ok": true, "duplicate": true` with the same `token`, and the licence list still holds one
  row for it, not two.
- **Admin login failures:** a wrong token answers 401 with "كلمة مرور الأدمن غير صحيحة" and issues
  no session; ten wrong attempts from one address inside ten minutes answer 429.
- **Session expiry:** after 30 minutes the next admin call answers 401 and the app asks for the
  token again. Nothing is lost; the screen just needs the login.
- **Bad deploy signs nothing:** with `LICENSE_SIGNING_KEY` missing, issuance answers 503
  "مفتاح التوقيع غير مهيأ على السيرفر" instead of a token.

Finally, clean up so no test licence is left active: revoke it, then remove the row with the
delete status of the same endpoint.

```bash
curl -s -X POST "$BASE/v1/admin/license/revoke" \
  -H "x-hisn-session: $SESSION" -H 'content-type: application/json' \
  -d "{\"tokenHash\":\"$TOKEN_HASH\",\"status\":\"delete\"}"
unset ADMIN_TOKEN SESSION
```

## Firestore housekeeping

Two new collections grow with use. Add TTL policies on their `expireAt` field in the console
(Firestore > TTL):

| Collection | Written by | TTL |
| --- | --- | --- |
| `admin_sessions` | one doc per admin login | `expireAt` = login + 30 min |
| `admin_auth_throttle` | failed admin logins, per source | `expireAt` = last failure + 20 min |

`replay_nonces` is unchanged and already carries an `expireAt`.

## Retiring the legacy path

Once every admin phone runs a build with no key material in it:

1. delete `verifyLegacyAdminSignature` and the `tokenHash`-only branch of
   `POST /v1/admin/license/issue` in `functions/index.js`, and the legacy branch's tests;
2. redeploy. Old admin builds stop working, which is the point: an old APK with the encrypted
   key in it is the only thing that can still mint a token without the server.

If an old APK may have leaked before that, treat the signing key as compromised: generate a new
keypair, ship a build that trusts the new public key, and reissue licences.

## Where things live

| Thing | Location |
| --- | --- |
| Signing key | Secret Manager, secret `LICENSE_SIGNING_KEY` |
| Admin token verifier | Secret Manager, secret `ADMIN_TOKEN_VERIFIER` |
| Master Admin Token itself | the vault entry `smsf master admin token`, nowhere else |
| Token signing and validation | `functions/licenseToken.js` (+ tests) |
| Admin session and throttle | `functions/adminAuth.js` (+ tests) |
| App-side session rules | `app/src/main/java/com/example/security/AdminSessionPolicy.kt` |
| Issue-request rules | `app/src/main/java/com/example/security/LicenseIssuePolicy.kt` |
| Public key the app trusts | `OfflineTokenEngine` (`PUB_MASK_HEX` / `PUB_XOR_HEX`) |
