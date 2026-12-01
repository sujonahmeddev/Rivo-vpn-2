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

# Always publish the test totals: a fail count of 0 in the annotations is proof
# the suite actually ran, not that it was skipped.
if [ -d "$REPORTS" ]; then
  python3 .github/scripts/junit-annotate.py "$REPORTS" --summary || true
fi

if [ "$RC" -ne 0 ]; then
  # Order matters: the Checks API keeps the first annotations, so the real test
  # failure messages are emitted before the generic compiler/Gradle noise.
  if [ -d "$REPORTS" ]; then
    echo "::group::Test report details"
    python3 .github/scripts/junit-annotate.py "$REPORTS" || true
    echo "::endgroup::"
  fi

  echo "::group::First errors from gradle $TASK"
  annotate '^(e: |\* Where:|> Task .*FAILED)' 6
  echo "::endgroup::"

  # Android Lint writes its findings to a report instead of the console, so the
  # first real lint errors are read from there (paths + messages).
  LINT_TXT="app/build/reports/lint-results-debug.txt"
  if [ -f "$LINT_TXT" ]; then
    echo "::group::Lint findings"
    grep -E ':( Error| Warning): ' "$LINT_TXT" | head -25 | while IFS= read -r line; do
      echo "::error::$(printf '%s' "$line" | tr -d '\r' | cut -c1-900)"
    done
    grep -E '^[0-9]+ errors?, [0-9]+ warnings?' "$LINT_TXT" | while IFS= read -r line; do
      echo "::error::lint summary: $line"
    done
    echo "::endgroup::"
  fi

  echo "::group::Failing tasks"
  annotate '^> Task .*(FAILED|SKIPPED)$|^BUILD FAILED' 15
  echo "::endgroup::"
fi

# Echo a short, greppable summary so size/verification numbers are readable
# from the Checks API (annotations) instead of only inside the raw step log.
for SUMMARY in app/build/outputs/apk/debug/*.apk; do
  [ -f "$SUMMARY" ] || continue
  echo "::notice::APK $(basename "$SUMMARY") $(stat -c%s "$SUMMARY") bytes ($(du -h "$SUMMARY" | cut -f1))"
done

exit "$RC"
