# Quality gates

Every push to any branch and every pull request runs `.github/workflows/ci.yml`.
A change is mergeable only when the single check **`ci-required`** is green; it
fails if any gate below fails. No gate needs a paid service or a Firebase
project: the Firestore rules job starts a local emulator on the runner.

## What runs

| Job | Gate | Fails when |
| --- | --- | --- |
| `static-analysis` | ktlint 1.5.0 on `app/src/**/*.kt`, `*.kts`, `app/*.kts` | formatting, import order, wildcard imports, unused imports, line length over 160 |
| `static-analysis` | detekt 1.23.8, `config/detekt/detekt.yml` | a rule in that config reports an issue |
| `secret-scan` | gitleaks 8.21.2 over the full git history | a credential appears in any commit |
| `functions` | `npm ci`, `npm run lint`, `npm test`, `npm audit --audit-level=high --omit=dev` | an ESLint error, a failing `node --test` test, or a high/critical advisory in production dependencies |
| `firestore-rules` | `npm run test:rules`: `firestore.test.js` against the Firestore emulator (`firebase-tools` 15 on JDK 21) | a rules test fails, or the emulator cannot start |
| `android` | `./gradlew testDebugUnitTest jacocoTestReport` | a unit test fails, or the project does not compile |
| `android` | `scripts/check-coverage.mjs` | line coverage is below the floor (currently 12.2%) |
| `android-instrumented` | `connectedDebugAndroidTest` on an API 30 emulator | a device test fails, or the emulator does not boot inside 15 minutes |
| `android` | `./gradlew assembleDebug` | the debug APK does not build |
| `android-lint` | `./gradlew lintDebug` | Android Lint reports an error-severity issue |

The Kotlin jobs run in parallel with the fast static and secret jobs, and all of
them gate `ci-required`. Gradle dependencies are cached by
`gradle/actions/setup-gradle`; the analysis binaries are cached under `.tools/`,
keyed on `scripts/quality.sh`.

## Run the same gates locally

```bash
./scripts/quality.sh              # ktlint + detekt + secret scan
./scripts/quality.sh ktlint       # just formatting
./scripts/quality.sh detekt       # just static analysis
./scripts/quality.sh secrets      # just the secret scan

./gradlew testDebugUnitTest jacocoTestReport
node scripts/check-coverage.mjs   # coverage floor, reads the Jacoco XML
./gradlew lintDebug assembleDebug

cd functions && npm ci && npm run lint && npm test && npm audit --audit-level=high --omit=dev

npm ci && npm run test:rules      # Firestore rules; needs JDK 21 on PATH
```

The rules tests need `firebase-tools`, which refuses to start the Firestore
emulator on a JDK below 21. On a machine with an older JDK, point `JAVA_HOME` at
a 21 install for that one command.

`scripts/quality.sh` downloads ktlint, detekt and gitleaks into `.tools/`
(git-ignored) and verifies each download against a pinned SHA-256, so a local run
and a CI run use byte-identical tools. If you bump a version, update both the
version and the checksum in that script.

## Why the rules are tuned this way

The app is a single-module Compose UI with large stateful screens and Arabic
copy, so a few detekt defaults would fire on every screen without pointing at a
defect. `config/detekt/detekt.yml` states the reasoning next to each change:

- Complexity and size rules (`LongMethod`, `CyclomaticComplexMethod`,
  `ComplexCondition`, `LongParameterList`, `TooManyFunctions`) exclude `**/ui/**`
  and use thresholds just above today's worst offender, so the codebase can only
  get tidier.
- `MagicNumber` and `MaxLineLength` are off in detekt because colours, dimensions
  and Arabic strings are pervasive, and ktlint already owns line length.
- `FunctionNaming` accepts PascalCase so Compose entry points stay idiomatic.
- Everything that has caught a real problem here stays on: swallowed exceptions,
  generic catch blocks, unused imports and members, wildcard imports, exception
  handling inside loops.

Line length is 160 (`.editorconfig`), which is where wrapping Compose call sites
and Arabic UI strings stop being useful.

## Coverage floor

`scripts/check-coverage.mjs` fails the build under 12.2% line coverage. It is a
ratchet: raise the floor when coverage improves, never lower it to make a red
build green. Test classes are excluded from the measurement because they are
always fully covered and would inflate it.

| When | Floor | Measured on main |
| --- | --- | --- |
| gate introduced | 10% | 10.35% (687 of 6638) |
| dispatch and matcher tests added | 11% | 11.16% (741 of 6640) |
| P1 hardening: heartbeat, duplicate guard, retention, pinning, Telegram | 12% | 12.12% (838 of 6917) |
| P2: signing moved to the server, local key material deleted | 11% (re-based, see below) | 11.06% (740 of 6690) |
| audit round 1: idempotency, rate limits, dispatcher and contrast tests | 11.5% | 11.60% (783 of 6752) |
| audit round 2: inbound gate, notification capture, pending issue, clock anchor | 11.9% | 12.02% (843 of 7016) |
| audit round 3: inbox catch-up, capability status | 12.2% | 12.34% (895 of 7251) |

The measured number is what the `android` job prints on every run, so the floor
can be moved up again the moment it climbs.

The P2 row is the one exception to "never lower it". Moving licence signing to
the server deleted about 180 lines of local crypto that the old suite covered
completely (key decryption and token signing), and replaced them with network and
Compose code the JVM suite cannot reach on this runner. Keeping the floor at 12%
would have meant writing filler tests for coverage rather than for behaviour. The
floor is re-based to the measured value and has to climb back to 12% as that code
gets testable seams. Override for a one-off look with
`MIN_LINE_COVERAGE=0.4 node scripts/check-coverage.mjs <path-to-xml>`.

## Secret scanning exceptions

`.gitleaks.toml` keeps the full default ruleset. It exempts only:

- unit and function test files, which use intentionally fake tokens and keys;
- one `generic-api-key` false positive: the byte-length constant
  `minPrivateKeyBytes`.

If the scanner flags something real, rotate the credential first, then remove it
from history (`git filter-repo`) before the branch can merge.

## Branch protection

`scripts/setup-branch-protection.sh` applies the required-check rule to `main`:

```bash
GITHUB_TOKEN=... ./scripts/setup-branch-protection.sh --apply
```

It requires `ci-required` on `main`, blocks force pushes and deletions, and does
**not** require a pull request or a review, so direct pushes to `main` keep
working for the owner. `enforce_admins` is false, so the owner can still bypass a
red gate; set it to true once the pipeline is trusted. Run it without `--apply`
to print the exact payload first.

**It is not applied, and that is a decision, not an oversight.** At the time of the original decision, the repository
was private on the free GitHub plan and the branch-protection API returned HTTP 403:

```
{"message":"Upgrade to GitHub Pro or make this repository public to enable this feature."}
```

On 9 December 2026 the owner decided to keep the repository private on the
current plan and leave `ci-required` advisory, instead of upgrading to GitHub Pro
or making the repository public. Nothing here is waiting to be finished: the gate
is a habit, not an enforcement. A red run is visible, but nothing blocks a push
to `main`, so treat a green `ci-required` as the condition for merging and never
merge a red one.

On December 10 the owner made the repository public. Branch protection has not
been changed as part of the SMS release. The pre-merge `ci-required` check still
applies.

If branch protection is requested, the script is ready to apply and the rule is in
force. A paid plan is the only route that keeps the repository private; making it
public would also enable protection, which is not advisable while it carries
shop-facing logic and release configuration.

Once protection is in force, the next step is to require a pull request on
`main` rather than only the status check. That matters the moment a second person
can push: it turns "the tests passed" into "someone else read the change and the
tests passed". A single owner pushing directly does not need it yet.

## Dependency advisories

`npm audit` in `functions/` reports eight moderate advisories with one root
cause: `uuid < 11.1.1`, reached through `teeny-request` -> `retry-request` ->
`google-gax` -> `@google-cloud/firestore` and `@google-cloud/storage` ->
`firebase-admin`. The advisory is a missing buffer bounds check in the v3, v5 and
v6 UUID generators when the caller supplies its own buffer. The Firebase SDKs do
not.

The gate fails on high and critical only, so this does not block CI, and `npm
audit fix` reports zero packages changed: the only fix on offer is a semver
major. Clearing it means `firebase-admin` 14, whose release notes list dropping
support for Node.js 18 and 20, so it also means moving the functions runtime to
Node 22 in `functions/package.json` and in the deploy configuration. That is a
deploy-time change, not a lockfile bump, so it is parked until the Firebase
deploy happens and is tracked there. `firebase-functions` 7 is the same story.

Revisit this section when the runtime moves to Node 22: at that point the bump
should be done in one commit and this section deleted.

## Known gaps

- Instrumented tests (`app/src/androidTest`) run in the `android-instrumented`
  job on an API 30 emulator with KVM enabled. That job is the slowest and the
  most sensitive to runner state: the emulator gets 15 minutes to boot, and a
  boot that misses it fails `ci-required`.
- The Firestore rules tests run in CI against the emulator, but only on the
  rules: they prove a client cannot read or write any collection. They do not
  exercise the Cloud Functions that hold the admin credentials, which are covered
  by the `functions` job instead.
- The release build (`assembleRelease`) is not part of this pipeline. It needs
  the upload keystore, so it runs from the separate manual `Release build`
  workflow, which signs with the repository secrets and verifies the certificate
  fingerprint before uploading the APK. See `docs/release-signing.md`.
