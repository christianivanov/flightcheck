#!/usr/bin/env bash
# Runs `flightcheck run` for the GitHub Action and puts the report in the job summary.
#
# A regression does not fail this step: the action's last step does that, so that the pull
# request gets its comment first. The exit code goes to the step's outputs instead.
set -uo pipefail

base="$INPUT_BASE"
if [[ -z "$base" ]]; then
  if [[ -z "${GITHUB_BASE_REF:-}" ]]; then
    echo "::error::flightcheck has nothing to compare with. Run it on pull_request, or set the base input."
    exit 2
  fi
  base="origin/$GITHUB_BASE_REF"
fi

results="$RUNNER_TEMP/flightcheck"
args=(run
  --base "$base"
  --base-label "${base#origin/}"
  --runs "$INPUT_RUNS"
  --fail-on "$INPUT_FAIL_ON"
  --project-dir "$INPUT_PROJECT_DIR"
  --output-dir "$results")
if [[ -n "$PR_NUMBER" ]]; then
  args+=(--head-label "PR #$PR_NUMBER")
fi
if [[ -n "$INPUT_COMMAND" ]]; then
  args+=(--command "$INPUT_COMMAND")
fi
if [[ -n "$INPUT_APP_PACKAGES" ]]; then
  args+=(--app-packages "$INPUT_APP_PACKAGES")
fi
if [[ -n "$INPUT_EXPLAIN" ]]; then
  if [[ -n "$INPUT_EXPLAIN_API_KEY" ]]; then
    args+=(--explain "$INPUT_EXPLAIN")
    if [[ -n "$INPUT_EXPLAIN_MODEL" ]]; then
      args+=(--explain-model "$INPUT_EXPLAIN_MODEL")
    fi
    case "$INPUT_EXPLAIN" in
      anthropic) export ANTHROPIC_API_KEY="$INPUT_EXPLAIN_API_KEY" ;;
      openai) export OPENAI_API_KEY="$INPUT_EXPLAIN_API_KEY" ;;
    esac
  else
    # Pull requests from forks get no secrets: still worth a report.
    echo "::warning::flightcheck has no explain-api-key, so the report has no explanations."
  fi
fi

java -jar "$FLIGHTCHECK_JAR" "${args[@]}"
exit_code=$?

echo "exit-code=$exit_code" >> "$GITHUB_OUTPUT"
echo "results-dir=$results" >> "$GITHUB_OUTPUT"
report="$results/flightcheck-report.md"
if [[ -f "$report" ]]; then
  echo "report=$report" >> "$GITHUB_OUTPUT"
  cat "$report" >> "$GITHUB_STEP_SUMMARY"
fi
