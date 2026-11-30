#!/usr/bin/env bash
# Runs a Gradle task so that the FIRST real errors are visible where it matters:
#   * full output stays in the step log,
#   * the first errors, failing tests and their assertion messages are re-emitted
#     as GitHub annotations (readable from the Checks API, not just the log),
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

REPORTS="app/build/test-results/testDebugUnitTest"

annotate() {
  # $1 = grep pattern, $2 = how many trailing lines to keep
  grep -E "$1" "$LOG" | tail -"$2" | while IFS= read -r line; do
    echo "::error::$(printf '%s' "$line" | tr -d '\r' | cut -c1-900)"
  done
}

if [ "$RC" -ne 0 ]; then
  echo "::group::First errors from gradle $TASK"
  annotate '^(e: |FAILURE: |\* What went wrong|\* Where:|> Task .*FAILED)' 25
  echo "::endgroup::"

  echo "::group::Failing tests"
  annotate '^[A-Za-z0-9_.$]+ > .*FAILED$|There were failing tests' 20
  echo "::endgroup::"

  # Real assertion/initialisation messages from the JUnit XML reports.
  if [ -d "$REPORTS" ]; then
    echo "::group::Test report details"
    python3 .github/scripts/junit-annotate.py "$REPORTS" || true
    echo "::endgroup::"
  fi

  echo "::group::Failing tasks"
  annotate '^> Task .*(FAILED|SKIPPED)$|^BUILD FAILED' 15
  echo "::endgroup::"
fi

exit "$RC"
