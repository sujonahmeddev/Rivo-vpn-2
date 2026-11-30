#!/usr/bin/env bash
# Runs a Gradle task so that the FIRST real errors are visible where it matters:
#   * full output stays in the step log,
#   * the first errors and the failing task line are re-emitted as GitHub
#     annotations (readable from the Checks API, not just the log viewer),
#   * the step still fails with Gradle's exit code.
#
# Usage: .github/scripts/gradle-annotate.sh :app:testDebugUnitTest [extra args...]
set -uo pipefail

TASK="$1"; shift || true
LOG="$(mktemp)"
trap 'rm -f "$LOG"' EXIT

set +e
gradle "$TASK" "$@" 2>&1 | tee "$LOG"
RC=${PIPESTATUS[0]}
set -e

if [ "$RC" -ne 0 ]; then
  echo "::group::First errors from gradle $TASK"
  # Kotlin compiler errors ("e: file:line:col: message"), Gradle failures and
  # JUnit/Android failures. Annotating a bounded number keeps output readable.
  grep -E '^(e: |w: .*deprecat|FAILURE: |\* What went wrong|\* Where:|> Task .*FAILED|.*(error|Error)(:| |$))' "$LOG" \
    | head -25 \
    | while IFS= read -r line; do
        clean="$(printf '%s' "$line" | tr -d '\r' | cut -c1-900)"
        echo "::error::${clean}"
      done
  echo "::endgroup::"
  echo "::group::Failing tests"
  grep -E '^[A-Za-z0-9_.$]+ > .*(FAILED|PASSED)?$|There were failing tests|AssertionError|ComparisonFailure|expected:|FAILED' "$LOG" \
    | tail -20 \
    | while IFS= read -r line; do
        echo "::error::$(printf '%s' "$line" | tr -d '\r' | cut -c1-900)"
      done
  echo "::endgroup::"
  echo "::group::Failing tasks"
  grep -E '^> Task .*(FAILED|SKIPPED)$|^BUILD FAILED' "$LOG" | tail -15 | while IFS= read -r line; do
    echo "::error::$(printf '%s' "$line" | tr -d '\r' | cut -c1-900)"
  done
  echo "::endgroup::"
fi

exit "$RC"
