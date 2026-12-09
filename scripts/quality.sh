#!/usr/bin/env bash
# Single entry point for the static quality gates. CI runs exactly these commands,
# so a green run locally means a green run in the pipeline (same tool versions,
# same checksums, same file set).
#
#   ./scripts/quality.sh            # ktlint + detekt + secret scan
#   ./scripts/quality.sh ktlint     # Kotlin formatting and import hygiene
#   ./scripts/quality.sh detekt     # Kotlin static analysis
#   ./scripts/quality.sh secrets    # gitleaks over the full git history
#   ./scripts/quality.sh tools      # just download/verify the tools
#
# Tools land in .tools/ (git-ignored) and are pinned by version and SHA-256.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS_DIR="$ROOT/.tools"

KTLINT_VERSION="1.5.0"
KTLINT_SHA256="a16be01dcc480aab2f55f444b620142152f66e31564b3b9376506d624c28a2ad"
DETEKT_VERSION="1.23.8"
DETEKT_SHA256="2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1"
GITLEAKS_VERSION="8.21.2"
GITLEAKS_SHA256="5bc41815076e6ed6ef8fbecc9d9b75bcae31f39029ceb55da08086315316e3ba"

log() { printf '\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

download() { # url dest sha256
  local url="$1" dest="$2" sha="$3"
  if [ -f "$dest" ] && echo "$sha  $dest" | sha256sum -c --status - 2>/dev/null; then
    return 0
  fi
  mkdir -p "$(dirname "$dest")"
  curl -sSLf -o "$dest.tmp" "$url" || fail "could not download $url"
  echo "$sha  $dest.tmp" | sha256sum -c --status - || { rm -f "$dest.tmp"; fail "checksum mismatch for $url"; }
  mv "$dest.tmp" "$dest"
}

ensure_ktlint() {
  download "https://github.com/pinterest/ktlint/releases/download/${KTLINT_VERSION}/ktlint" \
    "$TOOLS_DIR/ktlint" "$KTLINT_SHA256"
  chmod +x "$TOOLS_DIR/ktlint"
}

ensure_detekt() {
  download "https://github.com/detekt/detekt/releases/download/v${DETEKT_VERSION}/detekt-cli-${DETEKT_VERSION}-all.jar" \
    "$TOOLS_DIR/detekt-cli.jar" "$DETEKT_SHA256"
}

ensure_gitleaks() {
  if [ -x "$TOOLS_DIR/gitleaks" ]; then return 0; fi
  mkdir -p "$TOOLS_DIR"
  local tmp; tmp="$(mktemp -d)"
  download "https://github.com/gitleaks/gitleaks/releases/download/v${GITLEAKS_VERSION}/gitleaks_${GITLEAKS_VERSION}_linux_x64.tar.gz" \
    "$tmp/gitleaks.tgz" "$GITLEAKS_SHA256"
  tar -xzf "$tmp/gitleaks.tgz" -C "$tmp" gitleaks || fail "could not unpack gitleaks"
  mv "$tmp/gitleaks" "$TOOLS_DIR/gitleaks"
  chmod +x "$TOOLS_DIR/gitleaks"
  rm -rf "$tmp"
}

run_ktlint() {
  ensure_ktlint
  log "ktlint ${KTLINT_VERSION}"
  # Kotlin sources plus the Gradle Kotlin DSL build files.
  ( cd "$ROOT" && "$TOOLS_DIR/ktlint" --relative \
      "app/src/**/*.kt" \
      "*.kts" \
      "app/*.kts" )
}

run_detekt() {
  ensure_detekt
  log "detekt ${DETEKT_VERSION}"
  ( cd "$ROOT" && java -jar "$TOOLS_DIR/detekt-cli.jar" \
      --config "$ROOT/config/detekt/detekt.yml" \
      --build-upon-default-config \
      --input "$ROOT/app/src/main/java,$ROOT/app/src/test/java" \
      --report "sarif:$ROOT/build/detekt.sarif" \
      --parallel )
}

run_secrets() {
  ensure_gitleaks
  log "gitleaks ${GITLEAKS_VERSION}"
  ( cd "$ROOT" && "$TOOLS_DIR/gitleaks" detect \
      --source "$ROOT" \
      --config "$ROOT/.gitleaks.toml" \
      --redact --no-banner --exit-code 1 )
}

commands=("$@")
if [ ${#commands[@]} -eq 0 ]; then
  commands=(ktlint detekt secrets)
fi

for cmd in "${commands[@]}"; do
  case "$cmd" in
    ktlint) run_ktlint ;;
    detekt) run_detekt ;;
    secrets) run_secrets ;;
    tools) ensure_ktlint; ensure_detekt; ensure_gitleaks ;;
    *) fail "unknown command '$cmd' (use: ktlint, detekt, secrets, tools)" ;;
  esac
done
log "quality gates passed: ${commands[*]}"
