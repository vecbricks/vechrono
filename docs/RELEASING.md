# Releasing vechrono

From a green `main` to the jar on Maven Central, for version 0.1.0. For a later release, change the
version in each command.

**Who does what.** Anybody may prepare the pull request of step 2. The rest is the owner's, on their
machine and with their key: the release commit, the tag, the signature, the upload and the
publishing. No workflow publishes, and the repository holds no secret.

**What cannot be undone.** A version on Maven Central is final: it cannot be changed, replaced or
removed ([Central's rule](https://central.sonatype.org/publish/requirements/immutability/)). A
mistake is fixed by the next version. The button in step 6 is that point. "Going back", below, says
how to undo each step before it.

## Once for a machine

The owner needs:

- JDK 25, with `JAVA_HOME` set to it, and Maven 3.9 or later.
- The namespace `io.github.vecbricks`, verified at [the portal](https://central.sonatype.com).
  vfdlibm and jegg are published under it.
- A user token of the portal, in Maven's own settings as the server `central`, the name in
  `pom.xml` (`publishingServerId`).
- A GPG key whose public half is on a key server that Central reads, such as
  `keyserver.ubuntu.com`. Run `export GPG_TTY=$(tty)` and sign something once, so that the agent
  has the passphrase.

## 1. Check that main is ready

```sh
git fetch origin && git log -1 --format='%H %s' origin/main
gh run list -R vecbricks/vechrono -w ci.yml -b main -L 3
gh run list -R vecbricks/vechrono -w nightly.yml -L 3
gh issue list -R vecbricks/vechrono --label nightly-failure
```

- Every part of the release is merged (`PLAN.md`, "Scope, in order").
- CI is green on the last commit of `main`.
- The last night is green, and it ran on the code to be released. If the code moved since, run it
  again: `gh workflow run nightly.yml -R vecbricks/vechrono`.
- The benchmark results are committed under `bench/results/`.

## 2. Open and merge the pull request that prepares it

On a branch from `origin/main`. The pom stays at its `-SNAPSHOT`: step 3 sets the version.

1. `CHANGELOG.md`: the lines under `Unreleased` move under `## [0.1.0] - unreleased`, an empty
   `Unreleased` stays above, and the file ends with
   `[0.1.0]: https://github.com/vecbricks/vechrono/releases/tag/v0.1.0`. Step 3 sets the date.
2. `README.md`: the version of the dependency and the table of methods. `docs/USING.md` and
   `llms.txt` name the version too (a test compares them), and the guide lists what is missing. For
   0.1.0, take out the paragraph that says it is not released, and add a section "Speed", whose
   numbers link to their files under `bench/results/`.

```sh
dev/pr.sh reviewed high main '<what the review found>'
dev/pr.sh open main '[VECHRONO-12] Prepare the 0.1.0 release' <body file>
dev/merge_pr.py <number>
```

Then run the dry run on `main` and wait until it is green. It does what a release does with a key
made for the run: it builds, signs and checks the jars, runs the README's code against them, and
runs every job of CI. It uploads nothing.

```sh
gh workflow run release.yml -R vecbricks/vechrono --ref main
gh run list -R vecbricks/vechrono -w release.yml -c "$(git ls-remote origin main | cut -f 1)"
```

From this merge until step 3 is pushed, merge nothing else.

## 3. Commit, tag and push the release (owner)

```sh
git checkout main && git pull --ff-only
dev/release.sh --check 0.1.0
dev/release.sh 0.1.0
```

The second command checks the tree and changes nothing. The third sets the version, `<scm><tag>`,
the time that goes into the jars and the date in the changelog, runs every test and
`dev/jar-check.sh --release`, commits "Release 0.1.0", tags it `v0.1.0`, and commits "Start
0.1.1-SNAPSHOT". It works in a temporary worktree, so a failure leaves your checkout as it was.
Nothing has left the machine yet. Look at it, then push both commits and the tag:

```sh
git log --oneline -3 && git show v0.1.0 --stat
git push --atomic origin main v0.1.0
gh run list -R vecbricks/vechrono -w release.yml -b v0.1.0
```

These two commits are the only ones that reach `main` without a pull request. Its rule lets the
owners of the organization past for them, and nobody else.

The tag starts the dry run again, on the commit to be released, and it checks too that the tag, the
pom and `main` agree. The list is empty until GitHub has made the run: ask again. **Wait until it is
green.** Then:

```sh
git checkout v0.1.0
git status --short
```

The last command must print nothing.

## 4. Build, sign and upload (owner)

```sh
mvn -B -Prelease clean deploy
```

It runs the tests, builds the jar, the sources jar and the Javadoc jar, signs them and the pom, and
uploads all of it to the portal as one deployment. The command waits until the portal has
validated it, and prints its `deploymentId`. **Nothing is public yet:** `autoPublish` is off, so
the deployment waits for the owner.

If the command fails after the upload, look at
[the deployments](https://central.sonatype.com/publishing/deployments) before running it again. The
upload may be there and whole: for vfdlibm 0.1.0 the plugin failed to read the portal's answer,
and the deployment was good.

To see the files before anything leaves the machine, add `-DskipUpload=true`: the bundle is then
made and not uploaded. Step 5 checks it the same way, without its last part.

## 5. Check the staged jar before it is published (owner)

Still on the tag. First the bundle that was uploaded:

```sh
work=$(mktemp -d)
unzip -q target/central-publishing/central-bundle.zip -d "$work"
files=io/github/vecbricks/vechrono/0.1.0
ls "$work/$files"
dev/jar-check.sh --release "$work/$files/vechrono-0.1.0.jar"
for f in vechrono-0.1.0{.jar,-sources.jar,-javadoc.jar,.pom}; do
  gpg --verify "$work/$files/$f.asc" "$work/$files/$f" || echo "BAD: $f"
done
grep -n -m 1 '<version>' "$work/$files/vechrono-0.1.0.pom"
```

- `jar-check.sh` ends with `jar-check: passed`. It compares the licence files, the sources and the
  classes with this checkout, and runs a small program against the jar alone.
- Each signature is good and made by the owner's key, and no line says `BAD`.
- The version is `0.1.0`, with no `-SNAPSHOT`.

Then that the portal holds the same files. The token is the base64 form of `<name>:<password>` of
the portal's user token; `read` keeps it out of the shell's history:

```sh
id=<the deploymentId>
read -rs token
for f in vechrono-0.1.0{.jar,-sources.jar,-javadoc.jar,.pom}; do
  printf 'Authorization: Bearer %s' "$token" | curl -sSf -m 300 -H @- -o "$work/staged" \
    "https://central.sonatype.com/api/v1/publisher/deployment/$id/download/$files/$f" \
    && cmp "$work/staged" "$work/$files/$f" && echo "same: $f"
done
unset token
```

It must say `same` four times. In the portal, the deployment's state is `VALIDATED`, and it
holds one component, `io.github.vecbricks:vechrono:0.1.0`.

If anything is wrong, drop the deployment in the portal and go back.

## 6. Publish (owner)

Press **Publish** on the deployment in the portal. **From here on 0.1.0 is final.** The state
goes to `PUBLISHING` and then to `PUBLISHED`. The files appear on Central some time after that.

Check them as a stranger gets them, still on the tag, and in the shell of step 5, since this uses
its variables:

```sh
central=$(mktemp -d)
for f in vechrono-0.1.0{.jar,-sources.jar,-javadoc.jar,.pom}; do
  curl -sSf -m 300 -o "$central/$f" "https://repo1.maven.org/maven2/$files/$f" \
    && cmp "$central/$f" "$work/$files/$f" && echo "same: $f"
done
dev/jar-check.sh --release "$central/vechrono-0.1.0.jar"
git checkout main
```

A Maven build on this machine does not test the download, since step 4 also put the jar into the
local repository. Give such a build an empty one: `-Dmaven.repo.local=$(mktemp -d)`.

## 7. After it

```sh
gh workflow run readme-check.yml -R vecbricks/vechrono -f version=0.1.0
```

It compiles and runs the README's code with this version from Central, and fails if it is not there
yet. A run every week does the same with the latest release. When
it is green, close the release's issue. `main` is already at `0.1.1-SNAPSHOT`. Varka may now pin
0.1.0; it never pins a snapshot.

## Going back

| after step | how to undo it |
| :--- | :--- |
| 2, the merge | A pull request that fixes `main`. |
| 3, before the push | `git tag -d v0.1.0 && git reset --keep origin/main` |
| 3, the push | `git push origin :refs/tags/v0.1.0 && git tag -d v0.1.0`, then a pull request that fixes `main`, and step 3 again: it starts from any `-SNAPSHOT`. Somebody may have fetched the tag. |
| 4, the upload | Drop the deployment in the portal, then as for the push. The version is still free. |
| 6, the button | **Nothing.** Release 0.1.1 with the fix, and say in `CHANGELOG.md` what is wrong with 0.1.0. Never move the tag. |
