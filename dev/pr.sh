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
#   dev/pr.sh reviewed high <base> '<what it found and what became of it>'
#   dev/pr.sh covers <base>                     does a review cover the branch?
#   dev/pr.sh check <base> <title> <body file>  the title, the description and the size
#   dev/pr.sh open  <base> <title> <body file>  every check, then push and open
#   dev/pr.sh push                              push the fixes of an open pull request
#   dev/pr.sh self-test                         show each check failing
#
# <base> is main, or the branch below in a stack: the review read what the branch adds to it. Run
# the script on the branch, with nothing uncommitted.
#
# A review covers the branch if every commit that the branch adds to <base> was read, or is a later
# merge that git makes by itself. A commit that came in by a merge counts as any other. So a fix
# after the review needs a new one: record the review on the head that its one round of fixes made.
# The records are in the clone's .git/vechrono-reviews, shared by its worktrees and never pushed.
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

base_of() { git rev-parse -q --verify "origin/$1^{commit}" || no "no such base: origin/$1"; }

reviewed() {
  local level=${1:-} base=${2:-} note=${3:-} from
  case $level in high|xhigh|max) ;; *) no "the level must be high, xhigh or max" ;; esac
  [ -n "$note" ] || no "name the base, and say what the review found and what became of it"
  clean
  from=$(git merge-base "$(base_of "$base")" HEAD)
  # One line a record.
  echo "$(git rev-parse HEAD) $from $level $(date +%F) ${note//[$'\r\n']/ }" >> "$(record)"
  echo "recorded: $level on $(git rev-parse --short HEAD) of $(branch), over $base"
}

covers() {
  local base file at from rest commit auto
  base=$(base_of "${1:?base}")
  file=$(record)
  [ -s "$file" ] || no "no review of $(branch) is recorded; run /code-review high, then" \
    "dev/pr.sh reviewed high <base> '<findings>'"
  read -r at from rest < <(tail -n 1 "$file")
  [[ $at$from =~ ^[0-9a-f]{80}$ ]] || no "the last line of $file is no record: $at $from $rest"
  git merge-base --is-ancestor "$at" HEAD || no "the reviewed ${at:0:7} is not below HEAD"
  [ -z "$(git rev-list "$base..$from")" ] || no "the review began at ${from:0:7}, and" \
    "$(git rev-list --count "$base..$from") commits below it are not in origin/$1"
  for commit in $(git rev-list "$base..HEAD" "^$at"); do
    git rev-parse -q --verify "$commit^2" > /dev/null \
      || no "${commit:0:7} came after the reviewed ${at:0:7} and needs a review"
    # merge-tree fails on a conflict, and then the merge was somebody's decision.
    auto=$(git merge-tree --write-tree "$commit^1" "$commit^2" 2>/dev/null) \
      && [ "$auto" = "$(git rev-parse "$commit^{tree}")" ] \
      || no "the merge ${commit:0:7} was changed by hand and needs a review"
  done
}

# The rules that a later push could break too.
commits() {
  local base size
  base=$(base_of "${1:?base}")
  [ -z "$(git log --format=%B "$base..HEAD" | grep -i '^Co-Authored-By:' || true)" ] \
    || no "a commit message holds a Co-Authored-By line"
  size=$(git diff --numstat "$base...HEAD" -- ':(top)' ':(top,exclude)bench/results' \
    | awk '{ n += $1 + $2 } END { print n + 0 }')
  # The size leaves out results files, and a pull request may hold nothing else.
  ! git diff --quiet "$base...HEAD" || no "nothing differs from origin/$1"
  [ "$size" -lt "$CAP" ] || no "$size changed lines; a change is under $CAP"
  echo "$size changed lines"
}

check() {
  local base=${1:?base} title=${2:?title} body=${3:?body file} section
  [ -f "$body" ] || no "no such file: $body"
  [[ $title =~ ^\[VECHRONO(-[0-9]+)?\]\ [^\ ] ]] \
    || no "the title must start with [VECHRONO-<issue>] or [VECHRONO]"
  [ ${#title} -lt 80 ] || no "the title has ${#title} characters; it must have under 80"
  while read -r section; do
    grep -qxF "$section" "$body" || no "the description lacks the line: $section"
    # The section up to the next heading, less the template's comments and the blank lines.
    awk -v s="$section" '
      /^<!--/ { comment = 1 }
      comment { if (/-->[ \t]*$/) comment = 0; next }
      $0 == s { on = 1; next }
      /^### / { on = 0 }
      on && NF { said = 1 }
      END { exit !said }' "$body" || no "the description says nothing under: $section"
  done < <(grep '^### ' "$ROOT/.github/PULL_REQUEST_TEMPLATE")
  ! grep -qi '^Co-Authored-By:' "$body" || no "the description holds a Co-Authored-By line"
  commits "$base"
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
  covers "$base"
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
  commits "$base"
  holds "$base"
  covers "$base"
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
  fails 'says nothing under: ### What' check main "$good" "$ROOT/.github/PULL_REQUEST_TEMPLATE"
  fails 'no review of work' covers main
  fails 'the level must be' reviewed medium main x
  fails 'say what the review found' reviewed high main
  fails 'no such base' reviewed high other x
  echo x > a
  fails 'uncommitted' reviewed high main clean
  git checkout -q a
  passes reviewed high main $'two findings:\nboth fixed'
  passes covers main

  # Later merges: of the base, of a branch nobody read, and two decided by hand.
  git switch -q main; commit c 1; commit shared 1; git update-ref refs/remotes/origin/main HEAD
  git switch -q work; git merge -q --no-edit main
  passes covers main
  commit b 2
  fails 'needs a review' covers main
  passes reviewed high main 'one finding, fixed'
  git switch -q -c other; commit o 1; git switch -q work; git merge -q --no-ff --no-edit other
  fails 'needs a review' covers main
  passes reviewed high main clean
  git switch -q main; commit d 1; git update-ref refs/remotes/origin/main HEAD; git switch -q work
  git merge -q --no-commit --no-ff main > /dev/null; echo more >> d; git add -A
  git commit -q -m m
  fails 'changed by hand' covers main
  commit shared 2
  passes reviewed high main clean
  git switch -q main; git rm -q shared; git commit -q -m c
  git update-ref refs/remotes/origin/main HEAD; git switch -q work
  ! git merge -q main > /dev/null 2>&1 || { echo "no conflict to resolve"; failed=1; }
  git add shared; git commit -q -m m
  fails 'changed by hand' covers main

  # A stack: a review of the top alone does not cover the branch below it.
  passes reviewed high main clean
  git update-ref refs/remotes/origin/work HEAD
  git switch -q -c top; commit t 1
  passes reviewed high work clean
  passes covers work
  fails 'are not in origin/main' covers main

  git switch -q -c by; git commit -q --allow-empty -m $'x\n\nCo-Authored-By: x'
  fails 'commit message holds' commits main
  git switch -q -c results main; fails 'nothing differs' commits main
  mkdir -p bench/results; seq 2000 > bench/results/r; commit bench/results/r 1
  passes commits main
  git switch -q work; seq 1000 > long; commit long 1; mkdir sub; cd sub
  fails 'a change is under' commits main
  [ "$failed" = 0 ] && echo "self-test: every check passes and fails as it should"
  return "$failed"
}

case ${1:-} in
  reviewed|covers|commits|check|open|push) "$@" ;;
  self-test) self_test ;;
  *) sed -n '10,29s/^# \{0,1\}//p' "$SELF"; exit 2 ;;
esac
