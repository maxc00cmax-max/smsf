#!/usr/bin/env bash
# Applies the required-check rule to the default branch.
#
#   GITHUB_TOKEN=... ./scripts/setup-branch-protection.sh            # dry run, prints the payload
#   GITHUB_TOKEN=... ./scripts/setup-branch-protection.sh --apply    # applies it
#
# The token needs admin rights on the repository (classic: repo scope).
# What it enforces: `ci-required` must pass before a commit lands on main, and
# force pushes and branch deletion are blocked. Pull requests are not required
# and admins are not enforced, so the owner can still push directly; flip
# enforce_admins to true once the pipeline is trusted.
set -euo pipefail

REPO="${REPO:-maxc00cmax-max/smsf}"
BRANCH="${BRANCH:-main}"
CHECK="${CHECK:-ci-required}"
APPLY=0
[ "${1:-}" = "--apply" ] && APPLY=1

payload=$(cat <<JSON
{
  "required_status_checks": {
    "strict": false,
    "contexts": ["$CHECK"]
  },
  "enforce_admins": false,
  "required_pull_request_reviews": null,
  "restrictions": null,
  "allow_force_pushes": false,
  "allow_deletions": false,
  "required_conversation_resolution": false
}
JSON
)

url="https://api.github.com/repos/$REPO/branches/$BRANCH/protection"

if [ "$APPLY" -eq 0 ]; then
  echo "dry run: would PUT $url with"
  echo "$payload"
  echo "re-run with --apply to send it"
  exit 0
fi

: "${GITHUB_TOKEN:?set GITHUB_TOKEN to a token with admin rights on $REPO}"
code=$(curl -sS -o /tmp/branch-protection.json -w '%{http_code}' -X PUT \
  -H "Authorization: Bearer $GITHUB_TOKEN" \
  -H "Accept: application/vnd.github+json" \
  -H "X-GitHub-Api-Version: 2022-11-28" \
  -d "$payload" "$url")
if [ "$code" != "200" ]; then
  echo "error: GitHub returned HTTP $code" >&2
  cat /tmp/branch-protection.json >&2
  exit 1
fi
echo "applied: $BRANCH now requires the $CHECK check"
