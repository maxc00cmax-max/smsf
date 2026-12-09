# Licence issuance: runbook

Licence tokens are signed on the server. The app verifies them and cannot create them. This file
is the operator side: the two secrets, the one-time migration, the deploy order and how to check
it worked.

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

- Admin login: the licence screen accepts the Master Admin Token and the dashboard opens.
  A wrong token says "كلمة مرور الأدمن غير صحيحة" and nothing else changes.
- Issuance: issuing a licence shows the `HF1.` token once, and the licence appears in the server
  list with the same hash.
- Activation: entering that token on the target phone activates it, and
  `POST /v1/license/status` answers `active`.
- Session expiry: after 30 minutes the next admin call says the session ended and asks for the
  token again. Nothing is lost; the screen just needs the login.
- Revocation still bites: revoke the licence, wait for the heartbeat window, and the shop's
  dashboard shows the revoked verdict.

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
