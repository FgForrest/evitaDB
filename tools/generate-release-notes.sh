#!/bin/bash

#
#
#                         _ _        ____  ____
#               _____   _(_) |_ __ _|  _ \| __ )
#              / _ \ \ / / | __/ _` | | | |  _ \
#             |  __/\ V /| | || (_| | |_| | |_) |
#              \___| \_/ |_|\__\__,_|____/|____/
#
#   Copyright (c) 2025
#
#   Licensed under the Business Source License, Version 1.1 (the "License");
#   you may not use this file except in compliance with the License.
#   You may obtain a copy of the License at
#
#   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
#
#   Unless required by applicable law or agreed to in writing, software
#   distributed under the License is distributed on an "AS IS" BASIS,
#   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
#   See the License for the specific language governing permissions and
#   limitations under the License.
#

# Generate the deterministic skeleton of release notes for an evitaDB release.
#
# For a MAJOR release the body of the merged release pull request ("Release
# X.Y", dev -> master) is the skeleton: `/release-pr` curates it from the
# milestone issues and the user-facing commits, and the maintainer reviews it
# before merging. Without that pull request (no --release-sha, or none found),
# a MAJOR skeleton lists the milestone issues from tools/list-issues.sh only;
# raw commit subjects made the 2026.3 skeleton 115,000 characters long, close
# to GitHub's limit for a release body. A PATCH release lists the commits from
# tools/list-commits.sh. Always appends the GitHub "Full Changelog" compare
# trailer.
#
# This script is intentionally LLM-free; it produces the structural skeleton
# that the .claude/skills/release-notes skill then enriches with prose
# descriptions for the user-facing items.
#
# Usage:
#   ./generate-release-notes.sh --version vX.Y.Z [--base vA.B.C] [--milestone X.Y] [--release-sha SHA]
#
# --version    Required. The release being prepared (e.g. v2026.1.3 or v2026.1.0).
# --base       Optional. Previous release tag to compare against. If omitted,
#              the script picks the highest v* tag strictly less than --version
#              by listing matching tags and version-sorting them with `sort -V`.
# --milestone  Optional. GitHub milestone title (e.g. "2026.1"). When provided
#              and the milestone exists, the script runs in MAJOR mode. When
#              omitted (or the milestone does not exist), the script runs in
#              PATCH mode and uses commits only.
# --release-sha Optional, MAJOR mode only. The commit being released; the body
#              of the merged pull request "Release <milestone>" into master
#              that produced it becomes the skeleton. Falls back to the
#              milestone issues when no such pull request is found.

set -e
set -o pipefail

REPO="FgForrest/evitaDB"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

VERSION=""
BASE=""
MILESTONE=""
RELEASE_SHA=""

# Parse named arguments
while [ $# -gt 0 ]; do
  case "$1" in
    --version)
      VERSION="$2"
      shift 2
      ;;
    --base)
      BASE="$2"
      shift 2
      ;;
    --milestone)
      MILESTONE="$2"
      shift 2
      ;;
    --release-sha)
      RELEASE_SHA="$2"
      shift 2
      ;;
    -h|--help)
      sed -n '/^# Usage:/,/^# omitted/p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "Unknown argument: $1" >&2
      exit 1
      ;;
  esac
done

if [ -z "$VERSION" ]; then
  echo "Error: --version is required (e.g. --version v2026.1.3)" >&2
  exit 1
fi

# Normalize VERSION to start with 'v'
case "$VERSION" in
  v*) ;;
  *) VERSION="v$VERSION" ;;
esac

# Auto-resolve --base if not provided: pick the highest v* tag that is
# strictly less than the version being released, using semantic version sort.
# We append the target version into the candidate list and read the line
# immediately before it after `sort -V`, so this works whether or not the
# target version has already been tagged in the repository.
if [ -z "$BASE" ]; then
  BASE=$( (git tag -l 'v*'; printf "%s\n" "$VERSION") \
    | sort -V -u \
    | awk -v v="$VERSION" 'BEGIN { prev = "" }
                            $0 == v { print prev; exit }
                            { prev = $0 }' )
  if [ -z "$BASE" ]; then
    echo "Error: could not auto-detect previous release tag (no v* tag earlier than $VERSION)." >&2
    echo "       Provide --base explicitly." >&2
    exit 1
  fi
  echo "Resolved --base to $BASE" >&2
fi

# Strip the leading 'v' from versions for the helper scripts (they expect
# bare semver). Keep the v-prefixed values for the compare URL trailer.
BASE_BARE="${BASE#v}"
VERSION_BARE="${VERSION#v}"

# A first cut with a known release commit: use the body of the release pull
# request that produced it, looked up before anything else so that a failed
# milestone lookup cannot skip it. Only a pull request merged into master as
# exactly that commit, titled "Release <milestone>", with a body that starts with
# the expected heading and lists at least one bullet qualifies; anything else
# falls back to the milestone issues below, with a warning.
if [ -n "$MILESTONE" ] && [ -n "$RELEASE_SHA" ]; then
  if prs_json=$(gh api --paginate "/repos/$REPO/commits/$RELEASE_SHA/pulls"); then
    pr_body=$(printf '%s' "$prs_json" | jq -rs --arg sha "$RELEASE_SHA" --arg title "Release $MILESTONE" '
      add // [] | map(select(.merge_commit_sha == $sha and .base.ref == "master"
                             and .merged_at != null and .title == $title))
      | if length == 1 then (.[0].body // "") else "" end' | tr -d '\r')
    # A here-string, not `printf | grep -q`: grep -q exits at the first match,
    # and under pipefail the printf of a body larger than the pipe buffer then
    # dies of SIGPIPE and fails the whole test.
    if [ "${pr_body%%$'\n'*}" = "## What's Changed" ] && grep -q '^\* ' <<<"$pr_body"; then
      echo "Using the body of the release pull request merged as $RELEASE_SHA" >&2
      # Drop a compare trailer the body may already carry; the one below is
      # always last and always names this release.
      printf '%s\n' "$pr_body" | grep -v '^\*\*Full Changelog' | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}'
      printf "\n**Full Changelog**: https://github.com/%s/compare/%s...%s\n" "$REPO" "$BASE" "$VERSION"
      exit 0
    fi
    echo "Warning: no pull request 'Release $MILESTONE' was merged as $RELEASE_SHA — using the milestone issues." >&2
  else
    echo "Warning: failed to look up the release pull request of $RELEASE_SHA — using the milestone issues." >&2
  fi
fi

# Decide MAJOR vs PATCH mode. If a milestone is supplied, verify it exists in
# the repository before trusting it. An invalid milestone falls back to PATCH
# mode rather than aborting (the workflow always treats the prose pipeline as
# best-effort), but we distinguish a real "not found" answer from a gh API
# failure (auth, rate-limit, network) so CI diagnostics show the actual cause.
mode="patch"
if [ -n "$MILESTONE" ]; then
  if command -v gh >/dev/null 2>&1; then
    if milestones_json=$(gh api --paginate -H "Accept: application/vnd.github+json" \
        "/repos/$REPO/milestones?state=all&per_page=100"); then
      if printf '%s\n' "$milestones_json" | jq -e --arg milestone "$MILESTONE" \
          '.[] | select(.title == $milestone)' >/dev/null 2>&1; then
        mode="major"
      else
        echo "Warning: milestone '$MILESTONE' not found — falling back to patch mode." >&2
      fi
    else
      echo "Warning: failed to query milestones for '$REPO' via gh CLI — falling back to patch mode." >&2
    fi
  else
    echo "Warning: gh CLI unavailable — falling back to patch mode." >&2
  fi
fi

# Run the underlying generators and capture their output. Both scripts print
# their own '## What's Changed' header and section blocks; we strip those and
# re-emit a single header so we can merge them. Failures from either helper
# must propagate (they return 0 on legitimately empty output, so a non-zero
# exit always indicates a real error worth surfacing) and stderr is left
# untouched so the build log shows the actual cause.
issues_output=""
commits_output=""

if [ "$mode" = "major" ]; then
  issues_output=$("$SCRIPT_DIR/list-issues.sh" "$MILESTONE" "$BASE_BARE")
  # list-issues.sh does not report every failed listing; a milestone being
  # released always has issues, so an empty list means the data is missing.
  if ! grep -q '^\* ' <<<"$issues_output"; then
    echo "Error: list-issues.sh returned no issue for milestone '$MILESTONE'." >&2
    exit 1
  fi
else
  commits_output=$("$SCRIPT_DIR/list-commits.sh" "$BASE_BARE" "$VERSION_BARE")
fi

# Helper: extract a section from a script's output. Sections are introduced by
# `### <emoji> <name>` and terminated by the next `### ` line or EOF. Trims
# trailing blank lines.
#
# Note: this must not `exit` awk early once the section ends — with `set -e`
# + `pipefail`, an awk that closes stdin while `printf` upstream is still
# writing a large `$input` triggers a SIGPIPE/EPIPE ("printf: write error:
# Broken pipe") that aborts the whole script. Instead we clear the capturing
# flag and let awk drain the rest of stdin to a normal EOF.
_extract_section() {
  local input="$1"
  local heading_pattern="$2"
  printf "%s\n" "$input" \
    | awk -v pat="$heading_pattern" '
        BEGIN { capturing = 0; stopped = 0 }
        /^### / {
          if (capturing) { capturing = 0; stopped = 1; next }
          if (!stopped && index($0, pat) > 0) { capturing = 1 }
          next
        }
        capturing { print }
      ' \
    | sed -e '/./,$!d' -e :a -e '/^$/{$d;N;ba' -e '}'
}

# Helper: dedupe bullet lines that already appear in `existing` from `incoming`,
# keyed by lower-cased description (the part after the leading `* `, with any
# trailing `(#NNN)` or `(#NNN, [upgrade note](URL))` reference stripped). The dedupe is intentionally fuzzy
# so commits with the same wording as an issue title are dropped.
_dedupe_bullets() {
  local existing="$1"
  local incoming="$2"
  local existing_keys
  existing_keys=$(printf "%s\n" "$existing" \
    | sed -n 's/^\* \(.*\)$/\1/p' \
    | sed -E 's/[[:space:]]*\(#[0-9]+(, \[upgrade note\]\([^)]*\))?\)[[:space:]]*$//' \
    | tr '[:upper:]' '[:lower:]')

  printf "%s\n" "$incoming" | while IFS= read -r line; do
    case "$line" in
      \*\ *)
        key=$(printf "%s" "${line#\* }" \
          | sed -E 's/[[:space:]]*\(#[0-9]+(, \[upgrade note\]\([^)]*\))?\)[[:space:]]*$//' \
          | tr '[:upper:]' '[:lower:]')
        if printf "%s\n" "$existing_keys" | grep -Fxq "$key"; then
          continue
        fi
        printf "%s\n" "$line"
        ;;
      *)
        printf "%s\n" "$line"
        ;;
    esac
  done
}

# Helper: filter commit-derived bullets to drop non-user-facing items
# (CI/CD, build infrastructure, internal refactors, compilation fixes, etc.).
# This is a conservative pass — uncertain items are kept. The patterns are
# unique enough that POSIX-style substring matching works (no gawk-specific
# word boundaries) and the script remains portable to BSD/macOS awk.
_filter_user_facing() {
  printf "%s\n" "$1" | awk '
    /^\* / {
      lc = tolower($0)
      if (lc ~ /ci\/cd/) next
      if (lc ~ /github actions?/) next
      if (lc ~ /workflow file/) next
      if (lc ~ /workflow yaml/) next
      if (lc ~ /docker( |-)?(file|workflow|build)/) next
      if (lc ~ /compilation fix/) next
      if (lc ~ /tostring/) next
      if (lc ~ /code style/) next
      if (lc ~ /dependabot/) next
      if (lc ~ /bump .* version/ && lc !~ /dependency/) next
      print
      next
    }
    { print }
  '
}

# Build merged sections.
# Order: Breaking → Features → Bug Fixes → Dependencies upgrades.
# In MAJOR mode the issues are the only source, in PATCH mode the commits; the
# merge below keeps working for either, since the other output is empty.

issues_breaking=$(_extract_section "$issues_output" "☢️ Breaking changes")
issues_features=$(_extract_section "$issues_output" "🚀 Features")
issues_bugfixes=$(_extract_section "$issues_output" "🐛 Bug Fixes")
issues_deps=$(_extract_section "$issues_output" "⛓ Dependencies upgrades")

commits_breaking=$(_extract_section "$commits_output" "☢️ Breaking changes")
commits_features=$(_extract_section "$commits_output" "🚀 Features")
commits_bugfixes=$(_extract_section "$commits_output" "🐛 Bug Fixes")

commits_breaking=$(_filter_user_facing "$commits_breaking")
commits_features=$(_filter_user_facing "$commits_features")
commits_bugfixes=$(_filter_user_facing "$commits_bugfixes")

# Merge issues (authoritative) with commits (supplemental, deduped).
merged_breaking="$issues_breaking"
extra=$(_dedupe_bullets "$issues_breaking" "$commits_breaking")
if [ -n "$extra" ] && [ -n "$merged_breaking" ]; then
  merged_breaking=$(printf "%s\n%s" "$merged_breaking" "$extra")
elif [ -n "$extra" ]; then
  merged_breaking="$extra"
fi

# A commit-derived feature or fix is also dropped when it repeats a breaking bullet: a breaking pull request listed
# by list-issues.sh carries the same description as its commits.
merged_features="$issues_features"
extra=$(_dedupe_bullets "$(printf "%s\n%s" "$issues_features" "$issues_breaking")" "$commits_features")
if [ -n "$extra" ] && [ -n "$merged_features" ]; then
  merged_features=$(printf "%s\n%s" "$merged_features" "$extra")
elif [ -n "$extra" ]; then
  merged_features="$extra"
fi

merged_bugfixes="$issues_bugfixes"
extra=$(_dedupe_bullets "$(printf "%s\n%s" "$issues_bugfixes" "$issues_breaking")" "$commits_bugfixes")
if [ -n "$extra" ] && [ -n "$merged_bugfixes" ]; then
  merged_bugfixes=$(printf "%s\n%s" "$merged_bugfixes" "$extra")
elif [ -n "$extra" ]; then
  merged_bugfixes="$extra"
fi

# Print final body.
printf "## What's Changed\n"

if [ -n "$merged_breaking" ]; then
  printf "\n### ☢️ Breaking changes\n\n%s\n" "$merged_breaking"
fi

if [ -n "$merged_features" ]; then
  printf "\n### 🚀 Features\n\n%s\n" "$merged_features"
fi

if [ -n "$merged_bugfixes" ]; then
  printf "\n### 🐛 Bug Fixes\n\n%s\n" "$merged_bugfixes"
fi

if [ -n "$issues_deps" ]; then
  printf "\n### ⛓ Dependencies upgrades\n\n%s\n" "$issues_deps"
fi

# Compare URL trailer — always last, always present.
printf "\n**Full Changelog**: https://github.com/%s/compare/%s...%s\n" \
  "$REPO" "$BASE" "$VERSION"
