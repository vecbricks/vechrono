#!/usr/bin/env python3
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
"""Merge a pull request into main, with its title and description as the commit message.

    dev/merge_pr.py <number>              show the message, ask, merge
    dev/merge_pr.py <number> --dry-run    show the message and what would refuse it, change nothing
    dev/merge_pr.py <number> --squash     one commit in place of a merge commit
    dev/merge_pr.py --self-test           the checks, on made-up pull requests

What Apache Spark's dev/merge_spark_pr.py does for its commit messages, on GitHub's merge call:
main takes no direct push. The message is the title, the description, and these trailers:

    Closes #<number> from <owner>/<branch>.

    Authored-by: <each author of the pull request's own commits, one line each>
    Generated-by: <the line from the last section of the description>
    Signed-off-by: <who merges>

It refuses a pull request that is closed, a draft, based on a branch other than main, in conflict,
or without green checks. A merge commit is the default, since a squash gives a stack's next pull
request a base that does not hold its first commits. After a merge it offers to point at main the
pull requests that were based on the merged branch; run on a merged pull request, it does only
that. It needs `gh`, logged in, and Python 3.9.
"""

import argparse
import json
import re
import subprocess
import sys
import time

REPO = "vecbricks/vechrono"
TITLE = re.compile(r"\[VECHRONO(-[0-9]+)?\] \S")
AI_SECTION = "### Was this patch authored or co-authored using generative AI tooling?"
GENERATED = re.compile(r"^Generated-by: \S.*$", re.MULTILINE)


class Refused(Exception):
    pass


def run(args, stdin=None):
    """The output of a command. A failure is an exception that says why."""
    try:
        done = subprocess.run(
            args, input=stdin, capture_output=True, text=True, timeout=60, check=False
        )
    except subprocess.TimeoutExpired as e:
        raise Refused("no answer in 60 seconds: " + " ".join(args[:4])) from e
    if done.returncode != 0:
        raise Refused(done.stderr.strip() or done.stdout.strip() or "failed: " + " ".join(args))
    return done.stdout


def api(path, method="GET", payload=None):
    """One call of GitHub's API; every page of a list."""
    args = ["gh", "api", f"repos/{REPO}/{path}", "--method", method]
    if method == "GET":
        pages = json.loads(run(args + ["--paginate", "--slurp"]))
        return [x for page in pages for x in page] if isinstance(pages[0], list) else pages[0]
    return json.loads(run(args + ["--input", "-"], json.dumps(payload)))


def description(body):
    """The description as it goes into the commit, and its Generated-by lines."""
    body = re.sub(r"<!--.*?-->", "", (body or "").replace("\r\n", "\n"), flags=re.DOTALL)
    # A name after an @ in a commit message would notify its owner; an address stays whole.
    body = re.sub(r"(?<!\w)@(?=\w)", "", body)
    text, heading, last = body.partition(AI_SECTION)
    generated = GENERATED.findall(last)
    last = GENERATED.sub("", last).strip()
    # The lines move to the trailers; the section stays only if it says something else.
    if last and (generated or last.rstrip(".").lower() != "no"):
        text += heading + "\n\n" + last
    return re.sub(r"\n{3,}", "\n\n", text).strip(), list(dict.fromkeys(generated))


def authors(commits):
    """Who wrote the pull request's commits, in order; merges count only if there is no other."""
    own = [c for c in commits if len(c["parents"]) < 2] or commits
    people = {}
    for c in own:
        a = c["commit"]["author"]
        people.setdefault(a["email"].lower(), f"{a['name']} <{a['email']}>")
    return list(people.values())


def signer(people, name, email):
    """Who merges. An author keeps the address of the commits, not a second one."""
    if not name or not email:
        raise Refused("git has no user.name or user.email")
    for person in people:
        if person.rpartition(" <")[0] == name:
            return person
    return f"{name} <{email}>"


def message(pr, commits, name, email):
    """The title and the body of the commit."""
    text, generated = description(pr["body"])
    people = authors(commits)
    trailers = [f"Authored-by: {p}" for p in people] + generated
    trailers.append("Signed-off-by: " + signer(people, name, email))
    closes = f"Closes #{pr['number']} from {pr['head']['label'].replace(':', '/', 1)}."
    return pr["title"], "\n\n".join(p for p in (text, closes, "\n".join(trailers)) if p)


def refusals(pr, checks):
    """Why the pull request may not merge now; empty if it may."""
    if pr["merged"] or pr["state"] != "open":
        return ["it is " + ("merged" if pr["merged"] else "closed")]
    why = []
    if pr["draft"]:
        why.append("it is a draft")
    if not TITLE.match(pr["title"]):
        why.append("the title must start with [VECHRONO-<issue>] or [VECHRONO]")
    if not description(pr["body"])[0]:
        why.append("the description is empty")
    if pr["base"]["ref"] != "main":
        why.append(f"its base is {pr['base']['ref']}, not main: merge the one below it first")
    # A check that was run again is listed once, by its last run.
    last = {c["name"]: c for c in sorted(checks, key=lambda c: c["id"])}
    for name, c in sorted(last.items()):
        if c["status"] != "completed":
            why.append(f"the check {name} is {c['status']}")
        elif c["conclusion"] not in ("success", "skipped", "neutral"):
            why.append(f"the check {name} is {c['conclusion']}")
    # GitHub's own answer, which knows the checks that main requires.
    state = pr["mergeable_state"]
    if state != "clean" and not why:
        why.append(
            {
                "dirty": "it is in conflict with main",
                "blocked": "a check or a review that main requires is missing",
                "unknown": "GitHub has not worked out whether it merges; run this again",
            }.get(state, f"GitHub calls its state {state}")
        )
    return why


def read(number):
    """The pull request, once GitHub knows whether it merges, which it works out when asked."""
    for _ in range(5):
        pr = api(f"pulls/{number}")
        if pr["state"] != "open" or pr["mergeable_state"] != "unknown":
            break
        time.sleep(3)
    return pr


def checks_of(sha):
    pages = json.loads(
        run(["gh", "api", f"repos/{REPO}/commits/{sha}/check-runs", "--paginate", "--slurp"])
    )
    return [c for page in pages for c in page["check_runs"]]


def yes(question):
    try:
        return input(question + " (y/N) ").strip().lower() == "y"
    except EOFError:
        return False


def config(key):
    try:
        return run(["git", "config", "--get", key]).strip()
    except Refused:
        return ""


def untested(sha):
    """The titles of main's commits that the head lacks; a merge commit only joins others."""
    ahead = api(f"compare/{sha}...main")["commits"]
    return [c["commit"]["message"].split("\n")[0] for c in ahead if len(c["parents"]) < 2]


def merge(number, squash=False, dry_run=False):
    pr = read(number)
    if pr["merged"] and not dry_run:
        print(f"#{number} is merged already.")
        retarget(pr, len(api(f"commits/{pr['merge_commit_sha']}")["parents"]) < 2)
        return
    title, body = message(
        pr, api(f"pulls/{number}/commits"), config("user.name"), config("user.email")
    )
    print(f"{title}\n\n{body}\n")
    why = refusals(pr, checks_of(pr["head"]["sha"]))
    if why:
        raise Refused(f"#{number} may not merge: " + "; ".join(why))
    red = [
        c["name"]
        for c in checks_of("main")
        if c["status"] == "completed" and c["conclusion"] not in ("success", "skipped", "neutral")
    ]
    if red:
        print("Warning: main itself is red: " + ", ".join(sorted(set(red))))
    # A pull request that was pointed at main keeps the checks it had on its old base.
    missing = untested(pr["head"]["sha"])
    if missing:
        print("Warning: the checks may have run without these commits of main:")
        print("\n".join("  " + m for m in missing))
    method = "squash" if squash else "merge"
    how = "as one squashed commit" if squash else "with a merge commit"
    if dry_run:
        print(f"A dry run: #{number} could merge into main {how}. Nothing was changed.")
        return
    if not yes(f"Merge #{number} at {pr['head']['sha'][:7]} into main {how}?"):
        raise Refused("nothing was merged")
    # The sha makes GitHub refuse if something was pushed since the checks were read.
    payload = {
        "commit_title": title,
        "commit_message": body,
        "merge_method": method,
        "sha": pr["head"]["sha"],
    }
    unknown = f"#{number} may have merged: look at https://github.com/{REPO}/pull/{number}"
    try:
        done = api(f"pulls/{number}/merge", "PUT", payload)
    except KeyboardInterrupt:
        raise Refused("stopped during the merge. " + unknown) from None
    except Refused as e:
        # An answer that was lost does not say that nothing happened.
        try:
            merged = api(f"pulls/{number}")["merged"]
        except Refused:
            raise Refused(f"{e}\n{unknown}") from e
        if not merged:
            raise
        print(f"Merged, though the call failed: {e}")
    else:
        print(f"Merged as {done['sha'][:7]}: https://github.com/{REPO}/commit/{done['sha']}")
    retarget(pr, squash)


def retarget(pr, squash):
    """Offer to point at main the pull requests that were stacked on the merged branch."""
    # A fork's branch may have the name of a branch here, and nothing is stacked on it.
    if (pr["head"]["repo"] or {}).get("full_name") != REPO or pr["head"]["ref"] == "main":
        return
    again = f"run dev/merge_pr.py {pr['number']} again to point the ones stacked on it at main"
    try:
        stacked = [
            p
            for p in api("pulls?state=open&per_page=100")
            if p["base"]["ref"] == pr["head"]["ref"] and p["base"]["repo"]["full_name"] == REPO
        ]
        for above in stacked:
            name = f"#{above['number']} {above['title']}"
            if yes(f"{name}\nwas stacked on this branch. Point it at main?"):
                api(f"pulls/{above['number']}", "PATCH", {"base": "main"})
                print(f"#{above['number']} is based on main now")
                if squash:
                    print("Merge main into it: it holds the commits that the squash replaced.")
    except KeyboardInterrupt:
        raise Refused(f"#{pr['number']} is merged; {again}") from None
    except Refused as e:
        raise Refused(f"{e}\n#{pr['number']} is merged; {again}") from e


def self_test():
    import unittest
    from unittest.mock import patch

    def commit(name, email, parents=1):
        return {"parents": [{}] * parents, "commit": {"author": {"name": name, "email": email}}}

    def pull(**changes):
        pr = {
            "number": 7,
            "title": "[VECHRONO-3] Do a thing",
            "body": "### What?\n\nIt.\n\n" + AI_SECTION + "\n\nGenerated-by: Tool (Model 1)\n",
            "state": "open",
            "merged": False,
            "draft": False,
            "base": {"ref": "main"},
            "head": {
                "ref": "work",
                "label": "vecbricks:work",
                "sha": "a" * 40,
                "repo": {"full_name": REPO},
            },
            "merge_commit_sha": "c" * 40,
            "mergeable_state": "clean",
        }
        return {**pr, **changes}

    def check(conclusion="success", status="completed", name="build", id=1):
        return {"name": name, "status": status, "conclusion": conclusion, "id": id}

    ann, bob = commit("Ann", "ann@x.org"), commit("Bob", "bob@x.org")

    class Tests(unittest.TestCase):
        def test_message(self):
            title, body = message(pull(), [ann, commit("Z", "z@x.org", 2)], "Ann", "other@y.org")
            self.assertEqual(title, "[VECHRONO-3] Do a thing")
            self.assertEqual(
                body,
                "### What?\n\nIt.\n\nCloses #7 from vecbricks/work.\n\n"
                "Authored-by: Ann <ann@x.org>\nGenerated-by: Tool (Model 1)\n"
                "Signed-off-by: Ann <ann@x.org>",
            )
            # git reads the last paragraph as trailers, every line of it.
            parsed = run(["git", "interpret-trailers", "--parse"], f"{title}\n\n{body}\n")
            self.assertEqual(parsed.strip(), body.split("\n\n")[-1])

        def test_two_authors_and_another_merger(self):
            body = message(pull(), [ann, bob, ann], "Cy", "cy@x.org")[1]
            self.assertIn("Authored-by: Ann <ann@x.org>\nAuthored-by: Bob <bob@x.org>\n", body)
            self.assertTrue(body.endswith("\nSigned-off-by: Cy <cy@x.org>"))
            self.assertNotIn("co-authored-by", body.lower())

        def test_no_identity(self):
            with self.assertRaisesRegex(Refused, "user.name"):
                message(pull(), [ann], "", "")

        def test_description(self):
            self.assertEqual(description("a <!-- b\nc --> d\r\n\r\n\r\n\r\ne"), ("a  d\n\ne", []))
            self.assertEqual(
                description("ask @ann of `@Test`, a@b.org, 1 @ 2")[0],
                "ask ann of `Test`, a@b.org, 1 @ 2",
            )
            self.assertEqual(description("x\n\n" + AI_SECTION + "\n\nNo.")[0], "x")
            said = AI_SECTION + "\n\nThe tests only."
            self.assertEqual(description("x\n\n" + said), ("x\n\n" + said, []))
            self.assertEqual(description(None), ("", []))
            # A line quoted in another section is no trailer.
            self.assertEqual(description("Generated-by: a")[1], [])

        def test_refusals(self):
            self.assertEqual(refusals(pull(), [check(), check("skipped", name="other")]), [])
            for why, pr, checks in (
                ("merged", pull(state="closed", merged=True), []),
                ("closed", pull(state="closed"), []),
                ("draft", pull(draft=True), []),
                ("title", pull(title="Do a thing"), []),
                ("empty", pull(body="<!-- say what -->"), []),
                ("base is below", pull(base={"ref": "below"}), []),
                ("conflict", pull(mergeable_state="dirty"), []),
                ("requires", pull(mergeable_state="blocked"), []),
                ("run this again", pull(mergeable_state="unknown"), []),
                ("behind", pull(mergeable_state="behind"), []),
                ("build is failure", pull(), [check("failure")]),
                ("build is cancelled", pull(), [check("cancelled")]),
                ("build is in_progress", pull(), [check(None, "in_progress")]),
                ("build is failure", pull(), [check("failure", id=2), check(id=1)]),
            ):
                with self.subTest(why):
                    found = refusals(pr, checks)
                    self.assertEqual(len(found), 1, found)
                    self.assertIn(why, found[0])
            self.assertEqual(refusals(pull(), [check("failure", id=1), check(id=2)]), [])

        def merged(self, answers, pr=None, lost=False, fails=(), **options):
            """What a merge wrote to GitHub, with these answers to its questions."""
            pr, wrote = pr or pull(), []
            here = {"full_name": REPO}

            def fake_api(path, method="GET", payload=None):
                if any(path.startswith(f) and (wrote or pr["merged"]) for f in fails):
                    raise Refused("no network")
                if method != "GET":
                    wrote.append((method, path, payload))
                    if lost == "stopped":
                        raise KeyboardInterrupt
                    if lost:
                        pr["merged"] = lost == "but merged"
                        raise Refused("no answer")
                    return {"sha": "b" * 40}
                if path.endswith("/commits"):
                    return [ann]
                if path.startswith("commits/"):
                    return {"parents": [{}, {}]}
                if path.startswith("compare/"):
                    return {"commits": []}
                if path.startswith("pulls?"):
                    return [
                        {"number": 8, "title": "next", "base": {"ref": "work", "repo": here}},
                        {"number": 9, "title": "far", "base": {"ref": "next", "repo": here}},
                    ]
                return pr

            with (
                patch.dict(
                    globals(),
                    api=fake_api,
                    checks_of=lambda sha: [check()],
                    config=lambda key: "Ann",
                ),
                patch("builtins.input", side_effect=answers),
                patch("builtins.print"),
            ):
                try:
                    merge(7, **options)
                except Refused as e:
                    wrote.append(str(e))
            return wrote

        def test_merge(self):
            put, patched = self.merged(["y", "y"])
            self.assertEqual(put[:2], ("PUT", "pulls/7/merge"))
            self.assertEqual(put[2]["merge_method"], "merge")
            self.assertEqual(put[2]["sha"], "a" * 40)
            self.assertEqual(put[2]["commit_title"], "[VECHRONO-3] Do a thing")
            self.assertIn("Closes #7", put[2]["commit_message"])
            self.assertEqual(patched, ("PATCH", "pulls/8", {"base": "main"}))
            self.assertEqual(len(self.merged(["y", "n"])), 1)
            squashed = self.merged(["y", "n"], squash=True)
            self.assertEqual(squashed[0][2]["merge_method"], "squash")

        def test_nothing_written(self):
            self.assertEqual(self.merged([], dry_run=True), [])
            for answer in ("n", "", "yes please", EOFError):
                self.assertEqual(self.merged([answer]), ["nothing was merged"])
            refused = self.merged([], pr=pull(draft=True))
            self.assertEqual(refused, ["#7 may not merge: it is a draft"])

        def test_lost_answer(self):
            self.assertEqual(self.merged(["y"], lost="and not merged")[1:], ["no answer"])
            wrote = self.merged(["y", "n"], lost="but merged")
            self.assertEqual(len(wrote), 1, wrote)
            # Nothing says whether it merged, and the message must not say that it did not.
            unknown = "#7 may have merged"
            self.assertIn(unknown, self.merged(["y"], lost="x", fails=["pulls/7"])[-1])
            self.assertIn(unknown, self.merged(["y"], lost="stopped")[-1])

        def test_stack_after_a_failure(self):
            for fails in ("pulls?", "pulls/8"):
                wrote = self.merged(["y", "y"], fails=[fails])
                self.assertIn("#7 is merged; run dev/merge_pr.py 7 again", wrote[-1])
            again = self.merged(["y"], pr=pull(state="closed", merged=True))
            self.assertEqual(again, [("PATCH", "pulls/8", {"base": "main"})])

        def test_fork(self):
            for repo in ({"full_name": "ann/vechrono"}, None):
                head = {**pull()["head"], "repo": repo}
                self.assertEqual(len(self.merged(["y"], pr=pull(head=head))), 1)

        def test_untested(self):
            def said(name, parents):
                return {**commit("Z", "z@x.org", parents), "commit": {"message": name + "\n\nx"}}

            ahead = {"commits": [said("Merged", 2), said("New", 1)]}
            with patch.dict(globals(), api=lambda path: ahead):
                self.assertEqual(untested("a"), ["New"])

    suite = unittest.defaultTestLoader.loadTestsFromTestCase(Tests)
    return 0 if unittest.TextTestRunner().run(suite).wasSuccessful() else 1


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("number", type=int, nargs="?")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--squash", action="store_true")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if args.number is None:
        parser.error("name a pull request")
    try:
        merge(args.number, args.squash, args.dry_run)
    except Refused as e:
        print(f"merge_pr.py: {e}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nmerge_pr.py: stopped", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
