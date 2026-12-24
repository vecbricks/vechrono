#!/bin/bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Opens and updates pull requests, and refuses a head that no high review covers. Adapted from
# vecbricks/varka's dev/varka_ops (mark-reviewed.sh, review-covers.sh, open-pr.sh, push-ci.sh).
#
#   dev/pr.sh reviewed high '<what it found and what became of it>'
#   dev/pr.sh covers                            does a review cover HEAD?
#   dev/pr.sh check <base> <title> <body file>  the title, the description and the size
#   dev/pr.sh open  <base> <title> <body file>  every check, then push and open
#   dev/pr.sh push                              push the fixes of an open pull request
#   dev/pr.sh self-test                         show each check failing
#
# <base> is main, or the branch below in a stack. Run it on the branch, with nothing uncommitted.
#
# A review covers HEAD if it was recorded on HEAD, or if only merges came after it and each is
# the merge git makes by itself. So a fix after the review needs a new one: record the review on
# the head that its one round of fixes made. The records are in the clone's .git/vechrono-reviews,
# shared by its worktrees and never pushed.
set -euo pipefail

SELF=$(cd "$(dirname "$0")" && pwd)/$(basename "$0")
ROOT=$(dirname "$(dirname "$SELF")")
CAP=1000

no() { echo "pr.sh: $*" >&2; exit 1; }

branch() { git symbolic-ref -q --short HEAD || no "not on a branch"; }

record() {
  local dir
  dir=$(git rev-parse --path-format=absolute --git-common-dir)/vechrono-reviews
  mkdir -p "$dir"
  echo "$dir/$(branch | tr / +)"
}

clean() { [ -z "$(git status --porcelain)" ] || no "the worktree has uncommitted files"; }

reviewed() {
  local level=${1:-} note=${2:-}
  case $level in high|xhigh|max) ;; *) no "the level must be high, xhigh or max" ;; esac
  [ -n "$note" ] || no "say what the review found and what became of it"
  clean
  echo "$(git rev-parse HEAD) $level $(date +%F) $note" >> "$(record)"
  echo "recorded: $level on $(git rev-parse --short HEAD) of $(branch)"
}

covers() {
  local file at merge auto
  file=$(record)
  [ -s "$file" ] || no "no review of $(branch) is recorded; run /code-review high, then" \
    "dev/pr.sh reviewed high '<findings>'"
  at=$(tail -n 1 "$file" | cut -d ' ' -f 1)
  git merge-base --is-ancestor "$at" HEAD || no "the reviewed ${at:0:7} is not below HEAD"
  [ -z "$(git rev-list --first-parent --no-merges "$at..HEAD")" ] \
    || no "commits after the reviewed ${at:0:7} need a review:" \
      "$(git log --first-parent --no-merges --format=%h "$at..HEAD" | xargs)"
  for merge in $(git rev-list --first-parent --merges "$at..HEAD"); do
    auto=$(git merge-tree --write-tree "$merge^1" "$merge^2" 2>/dev/null | head -n 1) || true
    [ "$auto" = "$(git rev-parse "$merge^{tree}")" ] \
      || no "the merge ${merge:0:7} was changed by hand and needs a review"
  done
}

check() {
  local base=${1:?base} title=${2:?title} body=${3:?body file} section size
  [ -f "$body" ] || no "no such file: $body"
  [[ $title =~ ^\[VECHRONO(-[0-9]+)?\]\ [^\ ] ]] \
    || no "the title must start with [VECHRONO-<issue>] or [VECHRONO]"
  [ ${#title} -lt 80 ] || no "the title has ${#title} characters; it must have under 80"
  while read -r section; do
    grep -qxF "$section" "$body" || no "the description lacks the line: $section"
    # The lines of the section up to the next heading, less comments and blanks.
    awk -v s="$section" '$0 == s { on = 1; next } /^### / { on = 0 } on && NF && !/^<!--/' "$body" \
      | grep -q . || no "the description says nothing under: $section"
  done < <(grep '^### ' "$ROOT/.github/PULL_REQUEST_TEMPLATE")
  ! grep -qi '^Co-Authored-By:' "$body" || no "the description holds a Co-Authored-By line"
  git rev-parse -q --verify "origin/$base" > /dev/null || no "no such base: origin/$base"
  [ -z "$(git log --format=%B "origin/$base..HEAD" | grep -i '^Co-Authored-By:' || true)" ] \
    || no "a commit message holds a Co-Authored-By line"
  size=$(git diff --numstat "origin/$base...HEAD" -- . ':!bench/results' \
    | awk '{ n += $1 + $2 } END { print n + 0 }')
  [ "$size" -gt 0 ] || no "nothing differs from origin/$base"
  [ "$size" -lt "$CAP" ] || no "$size changed lines; a change is under $CAP"
  echo "title, description and size ($size lines) are in order"
}

# CI should test the change on the base that it will merge into.
holds() {
  git merge-base --is-ancestor "origin/$1" HEAD || no "HEAD lacks the last origin/$1; merge it"
}

open() {
  local base=${1:?base} title=${2:?title} body=${3:?body file}
  clean
  git fetch -q origin
  check "$base" "$title" "$body"
  holds "$base"
  covers
  git push -q -u origin "HEAD:refs/heads/$(branch)"
  gh pr create -R vecbricks/vechrono --base "$base" --head "$(branch)" --title "$title" \
    --body-file "$body"
}

push() {
  local base
  clean
  git fetch -q origin
  base=$(gh pr view "$(branch)" -R vecbricks/vechrono --json state,baseRefName \
    --jq 'select(.state == "OPEN").baseRefName') || no "no pull request of $(branch)"
  [ -n "$base" ] || no "the pull request of $(branch) is not open"
  holds "$base"
  covers
  git push -q origin "HEAD:refs/heads/$(branch)"
  echo "pushed $(git rev-parse --short HEAD) to $(branch)"
}

# Every check on a scratch repository under target/, each shown to pass and then to fail for its
# one reason. `mvn clean` removes the repository.
self_test() {
  local dir failed=0
  mkdir -p "$ROOT/target"
  dir=$(mktemp -d "$ROOT/target/pr-self-test.XXXXXX")
  export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null
  export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
  git init -q -b main "$dir/repo"
  cd "$dir/repo"
  commit() { echo "$2" >> "$1"; git add -A; git commit -q -m c; }
  passes() { bash "$SELF" "$@" > "$dir/out" 2>&1 || { echo "FAILED: $* : $(cat "$dir/out")"
    failed=1; }; }
  fails() {
    local why=$1; shift
    if bash "$SELF" "$@" > "$dir/out" 2>&1; then echo "PASSED, and should not: $*"; failed=1
    elif ! grep -qF -- "$why" "$dir/out"; then
      echo "failed for another reason than '$why': $(cat "$dir/out")"; failed=1
    fi
  }
  commit a 1
  git update-ref refs/remotes/origin/main HEAD
  git switch -q -c work
  local body=$dir/body good='[VECHRONO-3] Do a thing'
  grep '^### ' "$ROOT/.github/PULL_REQUEST_TEMPLATE" | sed 's/$/\n\nWords.\n/' > "$body"
  fails 'nothing differs' check main "$good" "$body"
  commit b 1
  passes check main "$good" "$body"
  passes check main '[VECHRONO] Do a thing' "$body"
  fails 'must start with' check main 'Do a thing' "$body"
  fails 'under 80' check main "[VECHRONO] $(printf 'x%.0s' {1..80})" "$body"
  sed '/^### Why/d' "$body" > "$dir/short"
  fails 'lacks the line: ### Why' check main "$good" "$dir/short"
  sed '/^### Why/,/^### Does/{/^Words/d}' "$body" > "$dir/empty"
  fails 'says nothing under: ### Why' check main "$good" "$dir/empty"
  { cat "$body"; echo 'Co-Authored-By: x'; } > "$dir/by"
  fails 'description holds a Co-Authored-By' check main "$good" "$dir/by"
  fails 'no such base' check other "$good" "$body"
  fails 'no review of work' covers
  fails 'the level must be' reviewed medium x
  fails 'say what the review found' reviewed high
  echo x > a
  fails 'uncommitted' reviewed high clean
  git checkout -q a
  passes reviewed high clean
  passes covers
  git switch -q main; commit c 1; git switch -q work
  git merge -q --no-edit main
  passes covers
  commit b 2
  fails 'need a review' covers
  passes reviewed high 'one finding, fixed'
  git switch -q main; commit d 1; git switch -q work
  git merge -q --no-commit --no-ff main; echo more >> d; git add -A; git commit -q -m m
  fails 'changed by hand' covers
  git switch -q -c by; git commit -q --allow-empty -m $'x\n\nCo-Authored-By: x'
  fails 'commit message holds' check main "$good" "$body"
  git switch -q work; seq 1000 > long; commit long 1
  fails 'a change is under' check main "$good" "$body"
  [ "$failed" = 0 ] && echo "self-test: every check passes and fails as it should"
  return "$failed"
}

case ${1:-} in
  reviewed|covers|check|open|push) "$@" ;;
  self-test) self_test ;;
  *) sed -n '10,26s/^# \{0,1\}//p' "$SELF"; exit 2 ;;
esac
