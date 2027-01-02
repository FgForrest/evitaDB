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

# Usage: ./script.sh "2026.1" "2025.8.15"
MILESTONE="$1"
BASE_VERSION="$2"

if [ -z "$MILESTONE" ]; then
  echo "Usage: $0 \"milestone title\" [\"base version\"]"
  echo "  milestone title  - GitHub milestone to list issues for (e.g. \"2026.1\")"
  echo "  base version     - previous release version to compare dependencies against (e.g. \"2025.8.15\")"
  echo "                     If omitted, derives release branch from milestone (e.g. release_2026-1)"
  exit 1
fi

REPO="FgForrest/evitaDB"

# Fetch milestone number
MILESTONE_NUMBER=$(gh api --paginate -H "Accept: application/vnd.github+json" "/repos/$REPO/milestones?state=all&per_page=100" | jq ".[] | select(.title == \"$MILESTONE\") | .number" | head -n 1)

if [ -z "$MILESTONE_NUMBER" ]; then
  echo "Milestone '$MILESTONE' not found in repository '$REPO'."
  exit 1
fi

# A body holds an upgrade note when it has a GitHub `> [!IMPORTANT]` block, the place where breaking changes describe
# what a user must do when upgrading.
NOTE_FILTER='((.body // "") | test("(^|\\n) *> *\\[!IMPORTANT\\]"))'

# Fetch issues with milestone
issues=$(gh issue list --repo "$REPO" --milestone "$MILESTONE" --state all --limit 1000 \
  --json number,title,labels,url,body \
  --jq ".[] | {number, title, url, labels: [.labels[].name], note: $NOTE_FILTER}")

# Merged pull requests of the milestone labelled as breaking: a breaking change made without an issue of its own
# would otherwise be missing from the release notes.
breaking_prs=$(gh pr list --repo "$REPO" --state merged --limit 1000 \
  --search "milestone:\"$MILESTONE\" label:\"breaking change\"" \
  --json number,title,url,body,closingIssuesReferences \
  --jq ".[] | {number, title, url, note: $NOTE_FILTER, closes: [.closingIssuesReferences[].number]}")

# Formats a breaking-change bullet. Its reference links the upgrade note when there is one; an item without a note
# is reported on stderr, so that the note can be added before the release is published.
#
# $1 - title of the issue or pull request
# $2 - its number
# $3 - URL of the issue or pull request whose body holds the upgrade note, empty when there is none
_breaking_entry() {
  if [ -n "$3" ]; then
    echo "* $1 (#$2, [upgrade note]($3))"
  else
    echo "Warning: breaking change #$2 has no [!IMPORTANT] upgrade note: $1" >&2
    echo "* $1 (#$2)"
  fi
}


# Grouping logic
declare -A groups
groups["breaking"]="☢️ Breaking changes"
groups["feature"]="🚀 Features"
groups["bugfix"]="🐛 Bug Fixes"

declare -a breaking=()
# numbers of the listed breaking issues
declare -A breaking_listed=()
# URL of every listed issue whose body holds an upgrade note, by issue number
declare -A note_urls=()
declare -a feature=()
declare -a bugfix=()

# Process each issue
while read -r issue; do
  number=$(echo "$issue" | jq -r '.number')
  title=$(echo "$issue" | jq -r '.title')
  url=$(echo "$issue" | jq -r '.url')
  if [ "$(echo "$issue" | jq -r '.note')" = "true" ]; then
    note_urls["$number"]="$url"
  fi
  labels=$(echo "$issue" | jq -r '.labels[]' 2>/dev/null || echo "")

  category=""
  while read -r label; do
    if [ -z "$label" ]; then
      continue
    fi

    if [ "$label" = "breaking change" ]; then
      category="breaking"
      break
    elif [ "$label" = "enhancement" ] || [ "$label" = "performance" ]; then
      [ -z "$category" ] && category="feature"
    elif [ "$label" = "bug" ] || [ "$label" = "maintenance" ]; then
      [ -z "$category" ] && category="bugfix"
    fi
  done <<< "$labels"

  entry="* $(echo "$title" | sed 's/^feat:/feat:/') (#$number)"

  if [ "$category" = "breaking" ]; then
    breaking+=("$(_breaking_entry "$title" "$number" "${note_urls[$number]}")")
    breaking_listed["$number"]=1
  elif [ "$category" = "feature" ]; then
    feature+=("$entry")
  elif [ "$category" = "bugfix" ]; then
    bugfix+=("$entry")
  fi
done < <(echo "$issues" | jq -c '.')

# Add the breaking pull requests that close none of the listed breaking issues - those are covered by the issue.
while read -r pr; do
  [ -n "$pr" ] || continue
  covered=false
  # the note is in the pull request, or else in the first listed issue it closes that has one
  pr_note_url=""
  if [ "$(echo "$pr" | jq -r '.note')" = "true" ]; then
    pr_note_url=$(echo "$pr" | jq -r '.url')
  fi
  while read -r closed; do
    [ -n "$closed" ] || continue
    if [ -n "${breaking_listed[$closed]}" ]; then
      covered=true
    fi
    if [ -z "$pr_note_url" ] && [ -n "${note_urls[$closed]}" ]; then
      pr_note_url="${note_urls[$closed]}"
    fi
  done < <(echo "$pr" | jq -r '.closes[]')
  if [ "$covered" = false ]; then
    # the conventional-commit type of a pull request title is dropped, as list-commits.sh drops it from subjects
    pr_title=$(echo "$pr" | jq -r '.title' | sed -E 's/^[a-z]+(\([^)]*\))?!?: //')
    breaking+=("$(_breaking_entry "$pr_title" "$(echo "$pr" | jq -r '.number')" "$pr_note_url")")
  fi
done < <(echo "$breaking_prs" | jq -c '.')

# Print sections
echo "## What’s Changed"
if [ "${#breaking[@]}" -gt 0 ]; then
  echo -e "\n### ${groups["breaking"]}\n"
  printf "%s\n" "${breaking[@]}"
fi

if [ "${#feature[@]}" -gt 0 ]; then
  echo -e "\n### ${groups["feature"]}\n"
  printf "%s\n" "${feature[@]}"
fi

if [ "${#bugfix[@]}" -gt 0 ]; then
  echo -e "\n### ${groups["bugfix"]}\n"
  printf "%s\n" "${bugfix[@]}"
fi

# ========================
# Dependencies upgrades
# ========================
# Extract all properties ending with .version from current and previous pom.xml,
# where previous pom.xml is taken from the release branch derived from the milestone argument.

# Helper: extract k=v lines for *.version from pom content passed on stdin
_extract_version_props() {
  sed -n '/<properties>/,/<\/properties>/{ s/.*<\([^><]*\.version\)>\([^><]*\)<.*/\1=\2/p }'
}

# Determine repo root and current pom
ROOT_DIR=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
CURRENT_POM="$ROOT_DIR/pom.xml"

if [ -f "$CURRENT_POM" ]; then
  current_props=$(cat "$CURRENT_POM" | _extract_version_props)
else
  current_props=""
fi

# Resolve the git ref for the previous release pom.xml.
# If a base version is provided (e.g. "2025.8.15"), use the tag "v2025.8.15".
# Otherwise, fall back to deriving a release branch from the milestone (e.g. "2025.7" -> "release_2025-7").
previous_props=""
if [ -n "$BASE_VERSION" ]; then
  base_tag="v$BASE_VERSION"
  previous_pom_content=$(git show "$base_tag:pom.xml" 2>/dev/null || echo "")
  if [ -z "$previous_pom_content" ]; then
    echo "Warning: Could not read pom.xml from tag '$base_tag'. Skipping dependency comparison." >&2
  else
    previous_props=$(printf "%s" "$previous_pom_content" | _extract_version_props)
  fi
else
  release_branch="release_${MILESTONE//./-}"
  if [ -n "$release_branch" ]; then
    # Try to fetch remote release branch pom.xml
    (git fetch origin "$release_branch":"refs/remotes/origin/$release_branch" -q >/dev/null 2>&1) || true
    previous_pom_content=$(git show "origin/$release_branch:pom.xml" 2>/dev/null || git show "$release_branch:pom.xml" 2>/dev/null || echo "")
    if [ -n "$previous_pom_content" ]; then
      previous_props=$(printf "%s" "$previous_pom_content" | _extract_version_props)
    fi
  fi
fi

# Compare and collect differences
if [ -n "$current_props" ] && [ -n "$previous_props" ]; then
  diffs=()
  while IFS='=' read -r key cur_val; do
    [ -n "$key" ] || continue
    prev_val=$(printf "%s\n" "$previous_props" | awk -F'=' -v k="$key" '$1==k{print $2; exit}')
    if [ -n "$prev_val" ] && [ "$prev_val" != "$cur_val" ]; then
      name="${key%.version}"
      diffs+=("$name ... $prev_val → $cur_val")
    fi
  done <<< "$current_props"

  if [ ${#diffs[@]} -gt 0 ]; then
    echo -e "\n### ⛓ Dependencies upgrades\n"
    printf "%s\n" "${diffs[@]}" | sort -f | while IFS= read -r line; do
      echo "- $line"
    done
  fi
fi