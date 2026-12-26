#!/usr/bin/env bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Compiles and runs the code of README.md as a client has it, from the class path and from the
# module path, with the jar of the latest release on Maven Central:
#
#   dev/readme-check.sh                  the README's code against Central's latest release
#   dev/readme-check.sh <version>        the same against this release, which must be there
#   dev/readme-check.sh --jar <jar>      the same against this jar, before a release
#   dev/readme-check.sh --self-test      the script's own checks, with planted defects, offline
#
# From vecbricks/vfdlibm's dev/readme-check.sh. The README's fenced blocks up to "What it has"
# are, in order: the example with java.time, the same with vechrono, three fragments (a result
# used again, a bitmap, Spark's microseconds), the dependency, and a module-info.java. The first
# two become a class each and must give equal arrays; the fragments go into methods that declare
# what they use; the dependency goes into a pom of its own, with the version of the latest release
# from Central's maven-metadata.xml in place of the README's. Maven gets an empty local
# repository, so the jar can only come from Central, and the repository's own record of where it
# came from must say so.
#
# Before the first release there is nothing on Central: while the pom is at 0.1.x and Central
# answers 404, the script says so and passes. A weekly workflow runs it
# (.github/workflows/readme-check.yml), and the release's dry run calls it with --jar.
#
# It needs python3 and a JDK 25 (java, javac) on the PATH, and mvn without --jar. It writes under a
# temporary directory it removes. Exit status: 0 when the code compiled and its output is right,
# 1 when it is not, 2 when it could not run (Central not reachable, a tool missing, a README that is
# not in the shape above).
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"

PY="$(cat <<'PYEOF'
import os
import re
import sys
import time
import urllib.error
import urllib.request

METADATA = 'https://repo1.maven.org/maven2/io/github/vecbricks/vechrono/maven-metadata.xml'
KINDS = ['java', 'java', 'java', 'java', 'java', 'xml', 'java']
MAIN = '''package example;

import io.github.vecbricks.vechrono.*;
import java.time.*;
import java.util.Arrays;

final class JavaTime {
%s}

final class Vechrono {
%s}

public final class Main {
  static LocalDateTimeVector again(InstantVector monday, InstantVector tuesday, ZoneId zone) {
%s    return local;
  }

  static InstantVector bitmap(long[] second, long[] nano, long[] valid) {
%s    return instants;
  }

  static void split(long[] micros, long[] second, long[] nano) {
    for (int i = 0; i < micros.length; i++) {
%s    }
  }

  static void check(boolean right, String what) {
    if (!right) {
      System.out.println("WRONG: " + what);
      System.exit(1);
    }
  }

  public static void main(String[] args) {
    ZoneId zone = ZoneId.of("America/New_York");
    int n = 1000;
    long[] micros = new long[n];
    long[] second = new long[n];
    long[] nano = new long[n];
    for (int i = 0; i < n; i++) {
      micros[i] = (i - 100) * 31_557_600_123_457L / 40;
    }
    split(micros, second, nano);
    for (int i = 0; i < n; i++) {
      Instant instant = Instant.EPOCH.plus(micros[i], java.time.temporal.ChronoUnit.MICROS);
      check(second[i] == instant.getEpochSecond() && nano[i] == instant.getNano(), "the split");
    }
    long[] expected = JavaTime.localSeconds(second, nano, zone);
    check(Arrays.equals(expected, Vechrono.localSeconds(second, nano, zone)), "the example");
    InstantVector in = InstantVector.ofEpochSecond(second, nano);
    InstantVector other = InstantVector.ofEpochSecond(new long[n], new long[n]);
    check(Arrays.equals(expected, again(other, in, zone).toEpochSecond(ZoneOffset.UTC)),
        "the result used again");
    long[] valid = new long[(n + 63) / 64];
    Arrays.fill(valid, -1L);
    valid[0] = ~1L;
    second[0] = Long.MAX_VALUE;
    check(bitmap(second, nano, valid).length() == n, "the bitmap");
    System.out.println("the README's code gives java.time's answers in " + n + " rows, "
        + (Main.class.getModule().isNamed() ? "as a module" : "on the class path"));
  }
}
'''
POM = '''<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>example</groupId>
  <artifactId>example</artifactId>
  <version>1</version>
  <dependencies>
%s  </dependencies>
</project>
'''


def die(message, status=2):
    print('readme-check: ' + message, file=sys.stderr)
    sys.exit(status)


def prepare(readme, directory, version):
    text = open(readme).read().split('\n## What it has\n')
    if len(text) != 2:
        die('%s has no heading "## What it has"' % readme)
    found = re.findall(r'^```(\w+)\n(.*?)^```$', text[0], re.S | re.M)
    kinds = [kind for kind, _ in found]
    if kinds != KINDS:
        die('the fenced blocks of the README are %s, not %s' % (kinds, KINDS))
    old, new, again, bitmap, split, dependency, module = [body for _, body in found]
    dependency, n = re.subn(r'(<artifactId>vechrono</artifactId>\s*<version>)[^<]*(</version>)',
                            lambda m: m.group(1) + version + m.group(2), dependency)
    if n != 1:
        die("the README's dependency on vechrono has no version")
    os.makedirs(directory + '/src/example')
    for name, body in (('src/example/Main.java', MAIN % (old, new, again, bitmap, split)),
                       ('module-info.java', module), ('pom.xml', POM % dependency)):
        with open(directory + '/' + name, 'w') as out:
            out.write(body)


def latest(pom_version):
    # Central answers 403 and 429 at times: a few tries before giving up.
    request = urllib.request.Request(METADATA, headers={'User-Agent': 'vechrono-readme-check'})
    last = None
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                found = re.search(r'<release>([^<]+)</release>', response.read().decode())
            if found:
                print(found.group(1))
                return
            die("Central's maven-metadata.xml has no <release>")
        except urllib.error.HTTPError as e:
            if e.code == 404 and pom_version.startswith('0.1.'):
                print('none')
                return
            last = e
        except OSError as e:
            last = e
        if attempt < 3:
            time.sleep(10 * (attempt + 1))
    die('cannot read %s: %s' % (METADATA, last))


if sys.argv[1] == 'latest':
    latest(sys.argv[2])
else:
    prepare(*sys.argv[2:])
PYEOF
)"

py() { python3 -I -c "$PY" "$@"; }

die() { echo "readme-check: $*" >&2; exit 2; }

# run_client <directory> <jar>: compiles the client of the directory and runs it, both ways.
run_client() {
  local dir="$1" jar="$2" vector=jdk.incubator.vector
  (
    # Joined by &&, since set -e does nothing on the left of the || below.
    cd "$dir" \
      && javac -nowarn --add-modules "$vector" -cp "$jar" -d classes src/example/Main.java \
      && java --add-modules "$vector" -cp "$jar:classes" example.Main \
      && cp module-info.java src/ \
      && javac -nowarn -p "$jar" -d module src/module-info.java src/example/Main.java \
      && java -p "$jar:module" -m example/example.Main
  ) || { echo "FAIL  the README's code did not compile, or gave a wrong answer (see above)"
         return 1; }
}

self_test() {
  local tmp failed=0
  tmp="$(mktemp -d)"
  # shellcheck disable=SC2064  # $tmp is a local, gone when the trap runs: expand it now
  trap "rm -rf '$tmp'" EXIT
  # The library's own sources stand for a release, so the test needs no build and no network.
  mkdir "$tmp/lib"
  javac -nowarn --add-modules jdk.incubator.vector -d "$tmp/lib" \
    "$root"/src/main/java/io/github/vecbricks/vechrono/*.java 2> "$tmp/javac" \
    || { cat "$tmp/javac"; die "the library does not compile"; }
  printf 'Automatic-Module-Name: io.github.vecbricks.vechrono\n' > "$tmp/manifest"
  jar --create --file "$tmp/lib.jar" --manifest "$tmp/manifest" -C "$tmp/lib" .

  # expect <what> <wanted status> <text> <sed program for the README>
  expect() {
    local what="$1" want="$2" text="$3" status out
    sed "$4" "$root/README.md" > "$tmp/README.md"
    rm -rf "$tmp/client"
    set +e
    out="$( (py prepare "$tmp/README.md" "$tmp/client" 9.9.9 \
      && run_client "$tmp/client" "$tmp/lib.jar") 2>&1)"
    status=$?
    set -e
    if [ "$status" -eq "$want" ] && grep -qF -- "$text" <<< "$out"; then
      echo "ok    $what: exit $status, with \"$text\""
    else
      echo "FAIL  $what: exit $status, wanted $want and \"$text\":"
      # shellcheck disable=SC2001  # sed indents each line
      sed 's/^/        /' <<< "$out"
      failed=1
    fi
  }
  expect "the README as it is" 0 "as a module" ''
  if ! grep -q '<version>9.9.9</version>' "$tmp/client/pom.xml"; then
    echo "FAIL  the pom does not take the version given"
    failed=1
  fi
  expect "an example with another answer" 1 "WRONG: the example" \
    's/ofInstant(instants, zone)/ofInstant(instants, ZoneOffset.UTC)/'
  expect "a split that rounds to zero" 1 "WRONG: the split" \
    's/Math.floorDiv(\(.*\), \(.*\));/\1 \/ \2;/'
  expect "a method that is not there" 1 "cannot find symbol" \
    's/ofInstant(tuesday/atInstant(tuesday/'
  expect "a module with another name" 1 "module not found" \
    's/requires io.github.vecbricks.vechrono/requires vechrono/'
  # shellcheck disable=SC2016  # the backquotes are the README's
  expect "a block of another kind" 2 "the fenced blocks" 's/^```xml$/```text/'
  expect "a dependency with no version" 2 "has no version" 's/<version>0.*<.version>//'
  # A java that fails in one of the two ways alone: each must fail the check.
  local way real
  real="$(command -v java)"
  mkdir "$tmp/bin"
  for way in -cp -m; do
    # shellcheck disable=SC2016  # the stub expands them, not this script
    printf '#!/usr/bin/env bash\n[[ " $* " != *" %s "* ]] || exit 1\nexec "%s" "$@"\n' \
      "$way" "$real" > "$tmp/bin/java"
    chmod +x "$tmp/bin/java"
    PATH="$tmp/bin:$PATH" expect "a java that fails with $way alone" 1 "did not compile" ''
  done
  [ "$failed" -eq 0 ] || { echo "readme-check: self-test failed"; exit 1; }
  echo "readme-check: self-test passed"
}

jar=
version=
case "${1:-}" in
  -h|--help) sed -n '/^# Compiles and runs/,/^[^#]/p' "$0" | sed '$d; s/^# \{0,1\}//'; exit 0 ;;
  --self-test) [ $# -eq 1 ] || die "--self-test takes no argument"; self_test; exit 0 ;;
  --jar) [ $# -eq 2 ] || die "--jar takes one jar"
         [ -f "$2" ] || die "no such file: $2"
         jar="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")" ;;
  "") ;;
  [0-9]*) [ $# -eq 1 ] || die "one version, please"; version="$1" ;;
  *) die "unknown argument $1" ;;
esac
for tool in python3 java javac; do
  command -v "$tool" > /dev/null || die "no $tool on PATH"
done
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

if [ -n "$jar" ]; then
  py prepare "$root/README.md" "$work/client" 0
  run_client "$work/client" "$jar"
  echo "readme-check: passed against $jar"
  exit 0
fi

command -v mvn > /dev/null || die "no mvn on PATH"
[ -n "$version" ] || version="$(py latest "$("$root/dev/release-version.sh" --version)")"
if [ "$version" = none ]; then
  echo "readme-check: no release is on Central yet, so there is nothing to check"
  exit 0
fi
echo "readme-check: vechrono $version from Central"
py prepare "$root/README.md" "$work/client" "$version"
(cd "$work/client" && mvn -B -q --no-transfer-progress "-Dmaven.repo.local=$work/m2" \
  org.apache.maven.plugins:maven-dependency-plugin:3.9.0:copy-dependencies \
  "-DoutputDirectory=$work/lib") \
  || { echo "FAIL  Maven did not get the README's dependency"; exit 1; }
name="vechrono-$version.jar"
record="$work/m2/io/github/vecbricks/vechrono/$version/_remote.repositories"
grep -qF "$name>central=" "$record" || { echo "FAIL  the jar did not come from Central"; exit 1; }
run_client "$work/client" "$work/lib/$name"
echo "readme-check: passed against vechrono $version"
