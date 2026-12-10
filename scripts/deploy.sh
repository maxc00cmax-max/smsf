#!/usr/bin/env bash
# One command to put the backend live: functions and Firestore rules, in that order.
#
#   ./scripts/deploy.sh --project my-firebase-project
#
# After the first run the project is remembered in .firebaserc, so later deploys
# are just ./scripts/deploy.sh.
#
# What it does not do: it does not touch secrets. LICENSE_SIGNING_KEY,
# ADMIN_TOKEN_VERIFIER and CHANNEL_SECRET_KEY live in Secret Manager and are set
# once by hand, because a private key must never travel through a script argument
# or a shell history file. See docs/licence-issuance.md.
#
# Requires the Firebase CLI (`npm i -g firebase-tools`) and a credential:
# either GOOGLE_APPLICATION_CREDENTIALS pointing at a service-account JSON, or
# FIREBASE_TOKEN from `firebase login:ci`, or an interactive `firebase login`.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

log() { printf '\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

PROJECT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --project) PROJECT="${2:-}"; shift 2 ;;
    --project=*) PROJECT="${1#*=}"; shift ;;
    -h|--help) sed -n '2,16p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) fail "unknown argument: $1" ;;
  esac
done

command -v firebase >/dev/null 2>&1 || fail "the Firebase CLI is not installed: npm i -g firebase-tools"

if [ -z "$PROJECT" ] && [ -f .firebaserc ]; then
  PROJECT="$(node -e 'const c=require("./.firebaserc");const p=c.projects&&c.projects.default;if(p)process.stdout.write(p)' 2>/dev/null || true)"
fi
[ -n "$PROJECT" ] || fail "no project: pass --project <id> once, or set it in .firebaserc (find the id in the Firebase console URL)"

if [ -z "${GOOGLE_APPLICATION_CREDENTIALS:-}" ] && [ -z "${FIREBASE_TOKEN:-}" ]; then
  log "no GOOGLE_APPLICATION_CREDENTIALS or FIREBASE_TOKEN set; falling back to an interactive login"
fi

log "project: $PROJECT"

log "functions: lint and tests (the same checks CI runs)"
(cd functions && npm ci --silent && npm run lint --silent && node --test >/dev/null)
log "functions: clean"

log "deploying functions and Firestore rules"
firebase deploy --only functions,firestore:rules --project "$PROJECT" --non-interactive

if [ ! -f .firebaserc ]; then
  printf '{\n  "projects": {\n    "default": "%s"\n  }\n}\n' "$PROJECT" > .firebaserc
  log "remembered the project in .firebaserc (commit it so the next deploy needs no arguments)"
fi

log "deployed"
cat <<'NEXT'

Next, and not optional: prove it actually signs.

  The full check list is in docs/licence-issuance.md, section "Checking it worked".
  It needs the Master Admin Token from the vault entry `smsf master admin token`.
  The one line that matters most is the issue call: a good answer carries
  "ok": true and a token starting with HF1. A 503 there means the signing key
  secret is missing on the project, and nothing is being issued yet.
NEXT
