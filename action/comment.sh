#!/usr/bin/env bash
# Posts the flightcheck report on the pull request as a single comment. Later pushes edit that
# same comment instead of adding new ones; it is found by the marker on the report's first line.
set -euo pipefail

marker='<!-- flightcheck-report -->'
comments="repos/$GITHUB_REPOSITORY/issues/$PR_NUMBER/comments"

# GitHub refuses comments over 65,536 characters. The job summary always has the whole report.
body="$RUNNER_TEMP/flightcheck-comment.md"
if (( $(wc -c < "$REPORT") > 65000 )); then
  {
    head -n 4 "$REPORT"
    echo
    echo "The full report is too long for a comment: see the [job summary]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID)."
  } > "$body"
else
  cp "$REPORT" "$body"
fi

ids=$(gh api --paginate "$comments" --jq ".[] | select(.body | startswith(\"$marker\")) | .id") || ids=""
existing="${ids%%$'\n'*}"

if [[ -n "$existing" ]]; then
  posted=$(gh api --method PATCH "repos/$GITHUB_REPOSITORY/issues/comments/$existing" -F body=@"$body" --jq .html_url) || posted=""
else
  posted=$(gh api --method POST "$comments" -F body=@"$body" --jq .html_url) || posted=""
fi

if [[ -n "$posted" ]]; then
  echo "Report posted: $posted"
else
  # Pull requests from forks get a read-only token.
  echo "::warning::flightcheck could not comment on the pull request. The report is in the job summary."
fi
