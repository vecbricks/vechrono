# Releasing vechrono

From a green `main` to the jar on Maven Central, for version 0.1.0. For a later release, change the
version in each command.

**Who does what.** Anybody may prepare the two pull requests (steps 2 and 7). The tag, the
signature, the upload and the publishing are the owner's, on their machine and with their key. No
workflow publishes, and the repository holds no secret.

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

## 2. Open and merge the release pull request

`main` takes changes only by a pull request with green checks, and its rule lets nobody past, so
the release commit is one too. On a branch from `origin/main`:

1. `pom.xml`: `<version>` is `0.1.0`, `<scm><tag>` is `v0.1.0`, and
   `project.build.outputTimestamp` is what `date -u +%FT%TZ` prints. That time goes into the jars,
   so two builds of the tag can be compared.
2. `CHANGELOG.md`: the lines under `Unreleased` move under `## [0.1.0] - <date>`, an empty
   `Unreleased` stays above, and the file ends with
   `[0.1.0]: https://github.com/vecbricks/vechrono/releases/tag/v0.1.0`.
3. `README.md`: the version of the dependency and the table of methods. For 0.1.0, take out the
   paragraph that says it is not released, and add a section "Speed", whose numbers link to their
   files under `bench/results/`. `grep -n 'not released' README.md` then finds nothing.

Build what a release builds, unsigned, and check it as a consumer has it:

```sh
mvn -B -Prelease -Dgpg.skip=true clean verify
dev/jar-check.sh --release
```

Then the review and the pull request, as for any change (`AGENTS.md`, "Reviewed before it opens"):

```sh
dev/pr.sh reviewed high main '<what the review found>'
dev/pr.sh open main '[VECHRONO-12] Release 0.1.0' <body file>
dev/merge_pr.py <number>
```

From this merge to that of step 7, merge nothing else: `main` holds a release version.

## 3. Tag the merged commit (owner)

```sh
git fetch origin
release=$(git rev-parse origin/main)
git log -1 --format='%H %s' "$release"
git show "$release:pom.xml" | grep -m 2 -e '<version>' -e '<tag>'
gh run list -R vecbricks/vechrono -w ci.yml -c "$release"
```

The commit must be the merge of step 2, with the version `0.1.0` and the tag `v0.1.0` in its pom,
and its CI on `main` must be green. A tag starts no workflow, so this run is the last one before the
release.

```sh
git tag -a v0.1.0 -m "vechrono 0.1.0" "$release"
git checkout v0.1.0
git status --short
```

The last command must print nothing. The tag stays on this machine until step 6.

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

```sh
git push origin v0.1.0
```

Then press **Publish** on the deployment in the portal. **From here on 0.1.0 is final.** The state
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

## 7. Start the next version

A pull request, `[VECHRONO] Start 0.1.1-SNAPSHOT`, sets `<version>` to `0.1.1-SNAPSHOT` and
`<scm><tag>` back to `HEAD` in `pom.xml`. After its merge, close the release's issue. Varka may
then pin 0.1.0; it never pins a snapshot.

## Going back

| after step | how to undo it |
| :--- | :--- |
| 2, the merge | A pull request that fixes `main`. Tag the later commit. |
| 3, the tag on this machine | `git tag -d v0.1.0` |
| 4, the upload | Drop the deployment in the portal, delete the tag, fix `main`, start again at step 3. The version is still free. |
| 6, the pushed tag, before the button | `git push origin :refs/tags/v0.1.0`. Somebody may have fetched it. |
| 6, the button | **Nothing.** Release 0.1.1 with the fix, and say in `CHANGELOG.md` what is wrong with 0.1.0. Never move the tag. |
