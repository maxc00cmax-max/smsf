# Release signing

The repository is now public. Signed Actions artifacts expire after one day,
but during that window anyone signed into GitHub with read access can download
them. The ungated APK is for the owner's pilot only and must not be distributed
to customers. Use the normal gated build for customer distribution. Before
building an ungated APK here, confirm the owner accepts the artifact audience
or use a private delivery route.

The release APK is signed with the project's own upload key, not with a debug
key and not with a key that lives in git.

## The key

| | |
| --- | --- |
| Keystore file | `smsf-release.jks` (PKCS12) |
| Alias | `hisn-release` |
| Algorithm | RSA 2048, SHA256withRSA |
| Distinguished name | `CN=Hisn Al-Rasayil, OU=Mobile, O=Hisn Al-Rasayil, L=Cairo, ST=Cairo, C=EG` |
| Validity | 2026-12-09 to 2054-04-26 (10000 days) |
| SHA-256 fingerprint | `AB:25:A7:36:E1:F8:73:59:71:44:AE:B3:1A:65:8A:CE:4D:91:DE:E8:F9:36:3B:77:6F:27:DA:BC:EA:38:43:C4` |
| SHA-1 fingerprint | `57:F8:2A:B9:60:74:B6:22:2F:A5:99:63:F9:DC:E1:C0:9C:7D:B5:EC` |

The store password and the key password are the same value: PKCS12 requires it,
and `keytool` refuses different ones. It is stored in the vault entry
**`smsf release keystore (hisn-release)`** (username field holds the alias). That
vault entry is the record of truth.

The keystore itself is kept in two places only: the vault entry's password, and
the base64 copy the owner holds. It is **not** in the repository and must never be
committed. `*.jks`, `*.keystore` and `debug.keystore` are git-ignored.

## Building a signed release locally

```bash
export KEYSTORE_PATH=/absolute/path/to/smsf-release.jks
export STORE_PASSWORD='...'      # from the vault entry
export KEY_PASSWORD='...'        # same value
export KEY_ALIAS=hisn-release
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. Check the signature:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

The SHA-256 it prints must match the fingerprint above.

## Building a signed release in CI

`.github/workflows/release.yml` is manual (`workflow_dispatch`). It:

1. decodes `RELEASE_KEYSTORE_BASE64` into the runner's temp directory,
2. prints the alias, fingerprint and validity of the restored key,
3. runs `./gradlew assembleRelease` with `KEYSTORE_PATH`, `STORE_PASSWORD`,
   `KEY_PASSWORD` and `KEY_ALIAS` set from secrets,
4. runs `apksigner verify --print-certs` and **fails the build unless the APK is
   signed with the fingerprint above**, so a wrong or missing key cannot produce
   a silently mis-signed release,
5. uploads the APK as the `release-apk` artifact.

Repository secrets (already set):

| Secret | Contents |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | base64 of `smsf-release.jks` |
| `RELEASE_STORE_PASSWORD` | store password |
| `RELEASE_KEY_PASSWORD` | key password (same value) |

## If the key is lost or leaked

- **Lost**: you cannot publish an update to an app already on Google Play under
  this key. The only recovery is Play App Signing key reset, which requires
  Google support and is not guaranteed. Keep the base64 delivery copy somewhere
  durable and offline as well as in the vault.
- **Leaked**: rotate. Generate a new keystore, update the three secrets and the
  `EXPECTED_CERT_SHA256` value in the workflow, and register the new certificate
  with Play. Every build before the rotation is still signed with the old key.

Rotating means: generate the keystore, `tools vault update` the vault entry with
the new password, replace the three repository secrets, update the fingerprint in
`.github/workflows/release.yml` and this document, and run the release workflow
once to prove the new signature.

## Two variants of the release build

The release workflow takes a `license_gate` input:

* `on` (default) is the normal build. A licence token is required to use the app, and the
  admin panel opens with the Master Admin Token.
* `off` builds the ungated variant and names the file `app-release-nogate.apk`. There is no
  activation screen, no token prompt, and the settings dashboard opens straight away. The
  licence code is still compiled in and still works; it is simply not required.

Both are signed with the same release key, so either installs over the other. Switching back to
the gated build is a rebuild with the input set to `on`, not a revert: nothing in the licensing
path was removed to make the ungated variant.

The switch is one Gradle property, `-PlicenseGate=false`, which becomes
`BuildConfig.LICENSE_GATE_ENABLED`. `SecurityRepository.evaluateActiveLicense` reads it in one
place, which is why every service, receiver and screen follows it without further changes.
