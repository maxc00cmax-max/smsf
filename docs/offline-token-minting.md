# Offline tokens: how one is minted, and what happens if the signing key is lost

The offline edition of the app opens only with a token signed by a key the build already carries. There
is no server in the loop: the app holds the public half of one key, and a token signed with the private
half is the only thing that opens it. The code is `app/src/main/java/com/example/security/OfflineToken.kt`.

## The order to do it in, because activation is one-way

Activating a token on an install does three things at once: it records the edition, it freezes the
settings, and from the next launch the PIN comes before anything else. There is no switch back to the
plain dashboard on that install short of reinstalling and clearing the app's data. So the order is:

1. Install the build and open it. The ungated build opens on the dashboard, not on a token screen.
2. Connect the bot, set the forwarding rule, the destination and the retention, and approve the money
   chat, which is the only setting that keeps working after activation.
3. Send a test message and check the log shows it forwarded.
4. Activate the token last, from the card on the dashboard, then choose the six digit PIN.

If the token is activated first, the settings freeze around whatever was set up at that moment.

## The shape of a token

```
smsf1.<base64url(payload)>.<base64url(signature)>
```

The payload is UTF-8 JSON with six fields:

```json
{"v":1,"kind":"user","deviceId":"pilot","issuedAtMs":1797023210032,"expiresAtMs":1799615210032,"name":"offline pilot user"}
```

- `kind` is `user` (opens the app) or `admin` (the recovery door when the PIN is forgotten).
- `issuedAtMs` and `expiresAtMs` are epoch milliseconds. `expiresAtMs: 0` means no expiry, and only an
  admin token may use it.
- `deviceId` is recorded at activation. **This build does not check it** against the phone, so it is a
  label, not a lock: a token works on any phone that installs the app. Treat a token like a licence key,
  not like a device lock.
- `name` is free text carried in the token and shown to nobody yet.

The signature is `SHA256withECDSA` (DER) over the exact payload bytes, base64url with no padding, over a
P-256 key.

## The key pair

| Half | Where it lives | What it is |
| --- | --- | --- |
| Private | The vault, entry `smsf offline token signing key (2026-12-11)`, password field: base64 of the PKCS#8 DER, one line. Nothing else. | Signs tokens. |
| Public | This repository: the `OFFLINE_TOKEN_PUBLIC_KEY` value in `.github/workflows/release.yml`. | The build trusts it. |

The public half is public by design and safe to read. The private half is never written to a file in the
repository, a build artifact, a log line, or a message. To mint, the private key is copied out of the
vault into a private sandbox file with the vault's own `write-file`, used, and deleted.

The build takes the key from a Gradle property or an environment variable:

```bash
./gradlew assembleRelease -PofflineTokenKey="$(cat offline-token-public-key.txt)"
# or
OFFLINE_TOKEN_PUBLIC_KEY="$(cat offline-token-public-key.txt)" ./gradlew assembleRelease
```

A build with no key set fails closed: it refuses every token with `النسخة دي مش متظبطة على مفتاح توكين.
كلّم اللي عملها.` That is deliberate. A key that could be set on the phone would make every token
forgeable.

## Minting a token

`scripts/mint-offline-token.mjs` does the signing with Node's own crypto. It reads the private key from a
file named by `SMSF_OFFLINE_TOKEN_KEY` and prints the token to stdout. It never prints the key.

```bash
# 1. Copy the private key out of the vault into a private file (the vault asks for this once per item).
tools vault write-file --name "smsf offline token signing key (2026-12-11)" --key password --return-channel whatsapp --json
# -> {"path": "/home/sandbox/.vault/.../password", ...}
install -m 600 /home/sandbox/.vault/.../password /tmp/offline-key.b64
base64 -d /tmp/offline-key.b64 > /tmp/offline-key.der      # PKCS#8 DER
openssl pkey -inform DER -in /tmp/offline-key.der -out /tmp/offline-key.pem

# 2. Mint.
SMSF_OFFLINE_TOKEN_KEY=/tmp/offline-key.pem \
  node scripts/mint-offline-token.mjs --kind user --days 30 --device-id pilot --name "offline pilot user"

# 3. Prove it before handing it over: the signature must verify against the public key in the build.
#    (Split the token on '.', base64url-decode parts 1 and 2, then:)
openssl dgst -sha256 -verify offline-token-public-key.pem -signature sig.der payload.json

# 4. Delete the key material from the sandbox.
rm -f /tmp/offline-key.b64 /tmp/offline-key.der /tmp/offline-key.pem
```

Always run step 3 against the public key the release workflow carries. A token signed by a different key
is refused by every build, and the app only says "التوكين مش موقّع بالمفتاح الصح".

## The expiries we issue, and why

- **User token: 30 days.** A pilot token, not a year. It is long enough to live through a fortnight of
  real use and short enough that the renewal path gets exercised while it is still cheap to fix. Seven
  days before forwarding stops there is a daily warning; after the expiry the app gives a week of grace,
  then forwarding stops while the queue, the log and the ledger stay exactly where they are. Renewal is
  minting a new user token and entering it on the token screen.
- **Admin token: 730 days (two years).** Long enough that a forgotten PIN never lands on an expired
  recovery credential, short enough that a leaked admin token is not a forever key. It is renewed the
  same way: mint a new admin token and keep it where the shop keeps its important papers.

An admin token has no grace period and no warning; the app only checks it at the moment it is used.

## If the private key is lost

One sentence, for the shop: **if the signing key is lost, no new token can ever be minted for these
builds, and the tokens already issued keep working until their own expiry dates run out.**

What that means in practice:

- The 30-day user token keeps the app working for 30 days, then the week of grace, then forwarding stops.
- The 730-day admin token keeps the recovery door open for the rest of its two years, so a forgotten PIN
  is still recoverable.
- After that, the only route back is a new build carrying a new public key, which means reinstalling the
  app on the shop's phone. Settings, the message log, the ledger and the queue live in the app's own
  storage and are not wiped by an update, but the shop must be told the install is a new key.

There is no way to recover a lost private key. It is not derivable from the public key, from the app, or
from any token. Keep the vault entry, and keep a second copy wherever the shop keeps its important
papers, decided by the owner of the business rather than by whoever is writing code this week.

## What a build proves, and what it cannot

- The release workflow fails if the public key is not inside the built APK: it greps the APK's dex for
  the key string and stops the build when it is missing. A green release run therefore means the artifact
  can verify tokens signed by this key.
- The workflow cannot prove a token opens the app on the shop's phone. That needs the phone.
