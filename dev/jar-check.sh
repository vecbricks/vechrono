#!/usr/bin/env bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Checks the library's jar from outside, as a consumer has it:
#
#   dev/jar-check.sh [--release] [<jar>]
#
# <jar> defaults to the one jar under target/ that is not a sources, javadoc or tests jar, so
# after `mvn -B verify` (or `mvn -B -DskipTests package`) it needs no argument; a jar downloaded
# from Central is checked by naming it, from the checkout of its release's tag. The checks:
#
#   1. The jar holds META-INF/LICENSE and META-INF/NOTICE, byte for byte the files at the root of
#      this checkout. A sources jar or a Javadoc jar beside the jar (<name>-sources.jar,
#      <name>-javadoc.jar, as the release profile builds them) must hold the same two files,
#      and beside them the first holds src/main/java, byte for byte, and the second a page for
#      each public class. One that is not there is said to be skipped, or, with --release, fails:
#      CI builds that profile's jars first and passes --release.
#   2. Its manifest names the module, Automatic-Module-Name: io.github.vecbricks.vechrono, and the
#      jar has no module-info.class beside that name.
#   3. Its classes are the ones of this checkout's src/main/java: each source file's class must
#      be there, and every class must be a source file's or, by its name (<Name>$...), nested
#      in one; which nested classes there should be is not known here. So a benchmark, a test
#      or a dependency's class in the jar fails here, though the tests and benchmarks share the
#      package. The main sources are taken to be what they are today, one package with one
#      top-level type a file; a second package or a second type in a file fails here until this
#      check learns it. Nothing else is in the jar but the manifest, the two licence files and
#      Maven's META-INF/maven/.
#   4. A consumer in a package of its own, compiled against the jar alone, gets java.time's answers
#      from the base level (toLocal by steps and by table, toInstant) and from the upper one
#      (plusNanos), once with the jar on the class path and once with both as modules. It fails
#      too if the jar's public classes, the names of their public methods and the number of
#      public overloads of each are not those it lists, so a class or a method made public by
#      mistake is found before it is published, whatever its name.
#
# The consumer is no test of a form: the suite is. It shows that the jar loads and links for
# somebody who has nothing else of this project. It is compiled at the Java release the jar's own
# classes were compiled at, read from VChrono.class. The options in JAVA_TOOL_OPTIONS go to the
# JVMs that run the consumer and to no other tool here, so CI's rows check the jar at their
# widths (-XX:UseAVX=2 -XX:MaxVectorSize=32, say).
#
# It needs a JDK that compiles and runs the jar's release (jar, javac and java: all three from
# JAVA_HOME if that is set, else from PATH) and cmp, and writes under a temporary directory it
# removes; a JDK that is too old is "could not run". Exit status: 0 when every check passed, 1
# when one failed (each failure is printed, and every check runs), 2 when it could not run.
set -uo pipefail
# cd prints the directory it found through CDPATH, which would join what pwd prints below.
unset CDPATH

MODULE=io.github.vecbricks.vechrono
PACKAGE_DIR=io/github/vecbricks/vechrono
VECTOR_MODULE=jdk.incubator.vector

die() { echo "jar-check: $*" >&2; exit 2; }

release_jars=0
while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help) sed -n '/^# Checks the library/,/^[^#]/p' "$0" | sed '$d'; exit 0 ;;
    --release) release_jars=1; shift ;;
    -*) die "unknown option $1" ;;
    *) break ;;
  esac
done
[ $# -le 1 ] || die "usage: dev/jar-check.sh [--release] [<jar>]"

# The consumer's JVM options, taken out of the environment so that jar and javac do not read
# them, nor print their notice of it on every call.
consumer_options="${JAVA_TOOL_OPTIONS:-}"
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS

root="$(cd "$(dirname "$0")/.." && pwd)" || die "cannot find the checkout"

# One JDK for all three tools: JAVA_HOME's when it is set, with no falling back to PATH's.
tool() {
  if [ -n "${JAVA_HOME:-}" ]; then
    [ -x "$JAVA_HOME/bin/$1" ] || die "JAVA_HOME is $JAVA_HOME, which has no bin/$1"
    echo "$JAVA_HOME/bin/$1"
  else
    command -v "$1" || die "no $1 on PATH, and JAVA_HOME is not set"
  fi
}
JAR="$(tool jar)" || exit 2
JAVAC="$(tool javac)" || exit 2
JAVA="$(tool java)" || exit 2
command -v cmp > /dev/null || die "no cmp on PATH"
# The line of -version that holds the version, whatever notice a JVM prints before it.
version_of() { "$1" -version 2>&1 | grep -m 1 -E '^(javac|openjdk|java) ' ; }
feature="$("$JAVA" -XshowSettings:properties -version 2>&1 \
  | sed -n 's/^ *java\.specification\.version = \([0-9]*\).*/\1/p' | head -1)"
[ -n "$feature" ] || die "cannot read the Java version of $JAVA"

if [ $# -eq 1 ]; then
  jar="$1"
else
  found=()
  for candidate in "$root"/target/*.jar; do
    case "$candidate" in
      *-sources.jar|*-javadoc.jar|*-tests.jar) ;;
      *) [ -f "$candidate" ] && found+=("$candidate") ;;
    esac
  done
  [ ${#found[@]} -eq 1 ] \
    || die "expected one jar under target/, found ${#found[@]}; build it or name the jar"
  jar="${found[0]}"
fi
[ -f "$jar" ] || die "no such jar: $jar"
jar="$(cd "$(dirname "$jar")" && pwd)/$(basename "$jar")"

work="$(mktemp -d)" || die "cannot make a temporary directory"
trap 'rm -rf "$work"' EXIT
# Both go on a class path and a module path, which a colon would split.
case "$jar$work" in
  *:*) die "a colon in the jar's path or the temporary directory's: $jar, $work" ;;
esac

failures=0
fail() { echo "FAIL  $*"; failures=$((failures + 1)); }
ok() { echo "ok    $*"; }

echo "jar-check: $jar"
echo "jar-check: $(version_of "$JAVA")"

"$JAR" tf "$jar" > "$work/listing" || die "cannot list $jar"
mkdir "$work/unpacked" || die "cannot unpack"
(cd "$work/unpacked" && "$JAR" xf "$jar") || die "cannot unpack $jar"

# The Java release the jar was compiled at, from a class file's major version (44 more than the
# release), so that the consumer is compiled as the jar was and no number is repeated here. A
# jar without the class fails check 3; the consumer is then tried at this JDK's own release.
RELEASE="$feature"
if [ -f "$work/unpacked/$PACKAGE_DIR/VChrono.class" ]; then
  major="$(od -An -tu1 -j7 -N1 "$work/unpacked/$PACKAGE_DIR/VChrono.class" | tr -d ' ')"
  [ -n "$major" ] && [ "$major" -gt 44 ] || die "cannot read VChrono.class's version"
  RELEASE=$((major - 44))
  [ "$feature" -ge "$RELEASE" ] \
    || die "the jar is Java $RELEASE, which $JAVA does not run: $(version_of "$JAVA")"
  "$JAVAC" --release "$RELEASE" -version > /dev/null 2>&1 \
    || die "$JAVAC does not compile --release $RELEASE: $(version_of "$JAVAC")"
fi
echo "jar-check: the jar's classes are Java $RELEASE"
[ -z "$consumer_options" ] || echo "jar-check: the consumer runs with $consumer_options"

# 1. The licence files.
for name in LICENSE NOTICE; do
  if ! grep -qx "META-INF/$name" "$work/listing"; then
    fail "META-INF/$name is not in the jar"
  elif ! cmp -s "$root/$name" "$work/unpacked/META-INF/$name"; then
    fail "META-INF/$name differs from this checkout's $name"
  else
    ok "META-INF/$name is this checkout's $name"
  fi
done
for kind in sources javadoc; do
  sibling="${jar%.jar}-$kind.jar"
  if [ ! -f "$sibling" ]; then
    if [ "$release_jars" -eq 1 ]; then
      fail "no $kind jar beside the jar, which --release requires (build with -Prelease)"
    else
      echo "skip  no $kind jar beside the jar (the release profile builds one)"
    fi
    continue
  fi
  mkdir "$work/$kind" || die "cannot unpack"
  (cd "$work/$kind" && "$JAR" xf "$sibling") || die "cannot unpack $sibling"
  for name in LICENSE NOTICE; do
    if cmp -s "$root/$name" "$work/$kind/META-INF/$name"; then
      ok "the $kind jar's META-INF/$name is this checkout's $name"
    else
      fail "the $kind jar has no META-INF/$name, or not this checkout's" \
        "(if it is older than the jar, build again with -Prelease)"
    fi
  done
done
if [ -d "$work/sources" ]; then
  if diff -r "$root/src/main/java" "$work/sources" -x META-INF > "$work/log" 2>&1; then
    ok "the sources jar holds this checkout's src/main/java"
  else
    fail "the sources jar is not this checkout's src/main/java:"
    sed 's/^/        /' "$work/log"
  fi
fi
if [ -d "$work/javadoc" ]; then
  # A public class has a page; <Name>.<Nested>.html is a nested one's.
  if [ -f "$work/javadoc/index.html" ]; then
    ok "the javadoc jar has an index.html"
  else
    fail "the javadoc jar has no index.html"
  fi
  for source in "$root/src/main/java/$PACKAGE_DIR"/*.java; do
    name="$(basename "$source" .java)"
    grep -qE "^public .*(class|enum|record|interface) $name\\b" "$source" || continue
    page="$(find "$work/javadoc" -path "*/$PACKAGE_DIR/$name.html" | head -n 1)"
    [ -f "$page" ] || fail "the javadoc jar has no page of $name"
  done
fi

# 2. The module's name. A manifest line ends in CR LF.
manifest="$work/unpacked/META-INF/MANIFEST.MF"
if [ ! -f "$manifest" ]; then
  fail "the jar has no META-INF/MANIFEST.MF"
elif tr -d '\r' < "$manifest" > "$work/manifest" \
    && grep -qxF "Automatic-Module-Name: $MODULE" "$work/manifest"; then
  ok "the manifest says Automatic-Module-Name: $MODULE"
else
  fail "the manifest has no line Automatic-Module-Name: $MODULE"
fi
if grep -q '\(^\|/\)module-info\.class$' "$work/listing"; then
  fail "the jar has a module-info.class beside its Automatic-Module-Name"
else
  ok "no module-info.class"
fi

# 3. The classes, and what else is there.
# A class belongs if it is <Name>.class or <Name>$<nested>.class for a source file
# src/main/java/<package>/<Name>.java: the tests and the benchmarks are in the same package, so
# the directory alone would not tell them apart.
sources=()
for source in "$root/src/main/java/$PACKAGE_DIR"/*.java; do
  # A package-info.java with no annotation compiles to no class; with one, to
  # package-info.class. Either way it is not a type, and its class is allowed below.
  [ "$(basename "$source")" = package-info.java ] && continue
  [ -f "$source" ] && sources+=("$(basename "$source" .java)")
done
[ ${#sources[@]} -gt 0 ] || die "no sources under $root/src/main/java/$PACKAGE_DIR"
grep '\.class$' "$work/listing" > "$work/classes"
strangers=""
while IFS= read -r class; do
  name="${class#"$PACKAGE_DIR"/}"
  name="${name%.class}"
  top="${name%%\$*}"
  known=0
  if [ "$class" = "$PACKAGE_DIR/$name.class" ] && [ "${name#*/}" = "$name" ]; then
    for source in "${sources[@]}"; do
      [ "$top" = "$source" ] && known=1
    done
    if [ "$name" = package-info ] \
        && [ -f "$root/src/main/java/$PACKAGE_DIR/package-info.java" ]; then
      known=1
    fi
  fi
  [ "$known" -eq 1 ] || strangers="$strangers$class"$'\n'
done < "$work/classes"
missing=""
for source in "${sources[@]}"; do
  grep -qx "$PACKAGE_DIR/$source.class" "$work/classes" || missing="$missing$source.java"$'\n'
done
if [ -n "$strangers" ]; then
  fail "classes that no file of src/main/java/$PACKAGE_DIR/ compiles to:"
  printf '%s' "$strangers" | sed 's/^/        /'
fi
if [ -n "$missing" ]; then
  fail "sources of src/main/java/$PACKAGE_DIR/ with no class in the jar:"
  printf '%s' "$missing" | sed 's/^/        /'
fi
if [ -z "$strangers$missing" ]; then
  ok "$(grep -c . "$work/classes") classes, the ones of the ${#sources[@]} files of src/main/java"
fi
others="$(grep -v '/$' "$work/listing" | grep -v '\.class$' \
  | grep -v -x -F -e META-INF/MANIFEST.MF -e META-INF/LICENSE -e META-INF/NOTICE \
  | grep -v "^META-INF/maven/")"
if [ -n "$others" ]; then
  fail "files that are neither classes, the manifest, the licence files nor Maven's metadata:"
  printf '%s\n' "$others" | sed 's/^/        /'
else
  ok "nothing else but the manifest, the licence files and META-INF/maven/"
fi

# 4. The consumer, on the class path and as a module.
mkdir -p "$work/src/consumer" "$work/classpath" "$work/modulepath" || die "cannot write"
cat > "$work/src/consumer/Consumer.java" <<'JAVA'
package consumer;

import io.github.vecbricks.vechrono.InstantVector;
import io.github.vecbricks.vechrono.LocalSteps;
import io.github.vecbricks.vechrono.Resolve;
import io.github.vecbricks.vechrono.VChrono;
import io.github.vecbricks.vechrono.ZoneData;
import io.github.vecbricks.vechrono.ZoneSteps;
import io.github.vecbricks.vechrono.ZoneTable;
import io.github.vecbricks.vechrono.Zones;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import jdk.incubator.vector.LongVector;

/** Uses the jar as a consumer would, and compares its lanes with java.time. */
public final class Consumer {

  private static final String PACKAGE = "io.github.vecbricks.vechrono.";

  /**
   * The types the library offers and the names of their methods, without those that every enum or
   * record has. {@code atZone*2} is two public methods of that name. A public class or method that
   * is not here must be added, on purpose, and a new overload counted.
   */
  private static final String OFFERED = """
      InstantVector: atZone*2 getEpochSecond*2 getNano*2 length nanoArray ofEpochMicros*4 \
          ofEpochMilli*4 ofEpochSecond*4 plusNanos*6 plusSeconds*6 secondArray toEpochMicros*2 \
          toEpochMilli*2 truncatedTo*2 validArray wrap*2
      LocalDateTimeVector: atZone*2 get*2 getDayOfMonth*2 getDayOfYear*2 getHour*2 \
          getMinute*2 getMonthValue*2 getNano*2 getSecond*2 getYear*2 length minusDays*6 \
          minusMonths*6 minusWeeks*6 minusYears*6 nanoArray of*4 ofEpochSecond*8 ofInstant*2 \
          plusDays*6 plusMonths*6 plusWeeks*6 plusYears*6 secondArray toEpochSecond*4 \
          toLocalDate*2 truncatedTo*2 until*2 validArray wrap*2
      LocalDateVector: atStartOfDay*2 epochDayArray get*2 getDayOfMonth*2 getDayOfYear*2 \
          getMonthValue*2 getYear*2 length lengthOfMonth*2 minusDays*6 minusMonths*6 \
          minusWeeks*6 minusYears*6 of*4 ofEpochDay*8 plusDays*6 plusMonths*6 plusWeeks*6 \
          plusYears*6 toEpochDay*2 toEpochDayInt*2 until*2 validArray wrap*2
      LocalSteps: count greatest least of*2 ofMicros*2 ofNanos*2 rule unit
      Resolve:
      VChrono: dayOfWeek*2 dayOfWeekMicros*2 dayOfWeekNanos*2 daysUntil daysUntilMicros \
          daysUntilNanos epochDay*2 epochDayMicros*2 \
          epochDayNanos*2 getDayOfMonth*2 getDayOfMonthMicros*2 getDayOfMonthNanos*2 \
          getDayOfYear*2 getDayOfYearMicros*2 getDayOfYearNanos*2 getHour*2 getHourMicros*2 \
          getHourNanos*2 getMinute*2 getMinuteMicros*2 getMinuteNanos*2 getMonthValue*2 \
          getMonthValueMicros*2 getMonthValueNanos*2 getSecond*2 getSecondMicros*2 \
          getSecondNanos*2 getYear*2 getYearMicros*2 getYearNanos*2 insideGap joinMicros*2 \
          joinMillis*2 microsUntil monthsUntil monthsUntilMicros monthsUntilNanos \
          plusDays*2 plusDaysMicros*2 plusDaysNanos*2 plusMonths*2 \
          plusMonthsMicros*2 plusMonthsNanos*2 plusNanos*2 plusNanosMicros*2 \
          plusNanosMicrosNano*2 plusNanosNano*2 plusNanosOneLong*2 plusYears*2 \
          plusYearsMicros*2 plusYearsNanos*2 \
          quarterOfYear*2 quarterOfYearMicros*2 quarterOfYearNanos*2 secondsUntil splitMicros*2 \
          splitMicrosNano*2 splitMillis*2 splitMillisNano*2 splitNanos splitNanosNano \
          toInstant*3 toInstantGapEnd*2 toInstantGapEndMicros*2 toInstantGapEndNanos*2 \
          toInstantKept*3 toInstantKeptMicros*3 toInstantKeptNanos*3 toInstantMicros*3 \
          toInstantNanos*3 toLocal*5 toLocalMicros*5 toLocalNanos*5 truncatedTo*2 \
          truncatedToMicros*2 truncatedToMicrosNano*2 truncatedToNano*2 truncatedToNanos*2 \
          weekBasedYear*2 weekBasedYearMicros*2 weekBasedYearNanos*2 weekOfWeekBasedYear*2 \
          weekOfWeekBasedYearMicros*2 weekOfWeekBasedYearNanos*2
      ZoneData: build bytes changeOffsets changes changesAt check fixed localChanges \
          offsetSecondsAt served size toInstantArgs toLocalArgs
      ZoneData$Check: closestWindowsSeconds compared failure gaps overlaps ruleChanges \
          stored
      ZoneSteps: count greatest least of*2 ofMicros*2 ofNanos*2 unit
      ZoneSteps$Unit:
      ZoneTable: covers has hasMicros hasNanos of ofMicros ofNanos unit
      ZonedDateTimeVector: get*2 getDayOfMonth*2 getDayOfYear*2 getHour*2 getMinute*2 \
          getMonthValue*2 getNano*2 getOffset*2 getSecond*2 getYear*2 getZone length \
          nanoArray ofLocal*2 \
          offsetArray secondArray toEpochSecond*2 toInstant*2 toLocalDateTime*2 \
          truncatedTo*2 validArray withEarlierOffsetAtOverlap*2 withLaterOffsetAtOverlap*2
      Zones: cached of
      """;

  /** Every 6 hours through 2025, so that the changes of the year are among them. */
  private static final long START = 1_735_689_600L;
  private static final int COUNT = 1464;

  private static int lanes;
  private static int wrong;

  private static void same(String what, ZoneId zone, long in, long got, long expected) {
    lanes++;
    if (got != expected) {
      wrong++;
      System.out.printf("%s in %s of %d: got %d, java.time %d%n", what, zone, in, got, expected);
    }
  }

  /** The base level: one vector at a time, by steps and by table, and back again. */
  private static void vectors(ZoneId zone) {
    var species = LongVector.SPECIES_PREFERRED;
    ZoneData data = Zones.of(zone.getRules());
    long least = START;
    long greatest = START + 21_600L * COUNT + 1799;
    ZoneSteps steps = ZoneSteps.of(data, least, greatest);
    ZoneTable table = ZoneTable.of(data);
    LocalSteps back = LocalSteps.of(data, Resolve.EARLIER, least - 86_400, greatest + 86_400);
    int[] scratch = new int[2 * species.length()];
    long[] in = new long[species.length()];
    for (int from = 0; from < COUNT; from += in.length) {
      for (int i = 0; i < in.length; i++) {
        in[i] = START + 21_600L * ((from + i) % COUNT) + 1799;
      }
      LongVector x = LongVector.fromArray(species, in, 0);
      long[] bySteps = VChrono.toLocal(x, steps).toArray();
      long[] byTable = VChrono.toLocal(x, table, scratch).toArray();
      long[] instants = VChrono.toInstant(x, back).toArray();
      for (int i = 0; i < in.length; i++) {
        long local = in[i] + zone.getRules().getOffset(Instant.ofEpochSecond(in[i]))
            .getTotalSeconds();
        same("toLocal by steps", zone, in[i], bySteps[i], local);
        same("toLocal by table", zone, in[i], byTable[i], local);
        same("toInstant", zone, in[i], instants[i],
            LocalDateTime.ofEpochSecond(in[i], 0, ZoneOffset.UTC).atZone(zone).toEpochSecond());
      }
    }
  }

  /** The upper level: whole arrays. */
  private static void arrays() {
    long[] second = new long[67];
    long[] nano = new long[67];
    for (int i = 0; i < second.length; i++) {
      second[i] = START + i;
      nano[i] = 14_925_373L * i;
    }
    InstantVector sum = InstantVector.ofEpochSecond(second, nano).plusNanos(1_500_000_000L);
    long[] seconds = sum.getEpochSecond();
    long[] nanos = sum.getNano();
    for (int i = 0; i < second.length; i++) {
      Instant expected = Instant.ofEpochSecond(second[i], nano[i]).plusNanos(1_500_000_000L);
      same("plusNanos, the second", ZoneOffset.UTC, second[i], seconds[i],
          expected.getEpochSecond());
      same("plusNanos, the nanosecond", ZoneOffset.UTC, second[i], nanos[i], expected.getNano());
    }
  }

  private static Map<String, Set<String>> offered() {
    var offered = new TreeMap<String, Set<String>>();
    for (String line : OFFERED.lines().toList()) {
      String[] words = line.split(":? +|:");
      offered.put(words[0], new TreeSet<>(List.of(words).subList(1, words.length)));
    }
    return offered;
  }

  /** The public methods as {@link #OFFERED} has them. */
  private static Set<String> publicMethods(Class<?> type) {
    Set<String> own = type.isEnum() ? Set.of("values", "valueOf")
        : type.isRecord() ? Set.of("equals", "hashCode", "toString") : Set.of();
    var overloads = new TreeMap<String, Integer>();
    for (Method method : type.getDeclaredMethods()) {
      if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic()
          && !own.contains(method.getName())) {
        overloads.merge(method.getName(), 1, Integer::sum);
      }
    }
    var found = new TreeSet<String>();
    overloads.forEach((name, count) -> found.add(count == 1 ? name : name + "*" + count));
    return found;
  }

  /**
   * The jar's classes that a consumer can name, public ones nested only in public ones, each with
   * its methods.
   */
  private static Map<String, Set<String>> publicClasses(String[] names) throws Exception {
    var found = new TreeMap<String, Set<String>>();
    for (int i = 1; i < names.length; i++) {
      Class<?> type = Class.forName(names[i], false, VChrono.class.getClassLoader());
      boolean reachable = true;
      for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
        reachable &= Modifier.isPublic(c.getModifiers());
      }
      if (reachable) {
        found.put(names[i].substring(PACKAGE.length()), publicMethods(type));
      }
    }
    return found;
  }

  /**
   * The first argument is the module the library must be in, empty for the unnamed module; the
   * rest are the names of the jar's classes.
   */
  public static void main(String[] args) throws Exception {
    for (String id : List.of("America/Los_Angeles", "Asia/Kathmandu", "+01:00")) {
      vectors(ZoneId.of(id));
    }
    arrays();
    Module module = VChrono.class.getModule();
    String in = module.isNamed() ? module.getName() : "";
    System.out.printf("%d lanes at %d bits, %d wrong; the library is in %s%n", lanes,
        LongVector.SPECIES_PREFERRED.vectorBitSize(), wrong,
        in.isEmpty() ? "the unnamed module" : "module " + in);
    if (!args[0].equals(in)) {
      System.out.printf("expected the library in module \"%s\"%n", args[0]);
      System.exit(1);
    }
    Map<String, Set<String>> found = publicClasses(args);
    Map<String, Set<String>> offered = offered();
    if (!found.equals(offered)) {
      var types = new TreeSet<>(found.keySet());
      types.addAll(offered.keySet());
      for (String type : types) {
        if (!Objects.equals(found.get(type), offered.get(type))) {
          System.out.printf("the public methods of %s are %s, and dev/jar-check.sh lists %s%n",
              type, found.get(type), offered.get(type));
        }
      }
      System.exit(1);
    }
    System.exit(wrong == 0 && lanes > 0 ? 0 : 1);
  }

  private Consumer() {}
}
JAVA
cat > "$work/src/module-info.java" <<JAVA
module consumer {
  requires $MODULE;
  requires $VECTOR_MODULE;
}
JAVA

# The jar's classes as Java names, for the consumer to ask each whether it is public.
names=()
while IFS= read -r class; do
  class="${class%.class}"
  names+=("${class//\//.}")
done < "$work/classes"

# What javac and java print, less their warning that an incubating module is in use and the
# JVM's notice of its options: those lines whole and no other, so that an error which names the
# module is still shown.
show() {
  grep -v -x \
      -e "warning: \(\[incubating\] \)\?using incubating module(s): $VECTOR_MODULE" \
      -e "1 warning" \
      -e "WARNING: Using incubator modules: $VECTOR_MODULE" \
      -e "Picked up JAVA_TOOL_OPTIONS: .*" "$work/log" \
    | sed 's/^/        /'
}
# Runs the consumer's JVM, with the options this script was given for it.
consumer() { JAVA_TOOL_OPTIONS="$consumer_options" "$JAVA" "$@"; }

if "$JAVAC" --release "$RELEASE" --add-modules "$VECTOR_MODULE" -cp "$jar" -d "$work/classpath" \
    "$work/src/consumer/Consumer.java" > "$work/log" 2>&1 \
  && consumer --add-modules "$VECTOR_MODULE" -cp "$jar:$work/classpath" consumer.Consumer "" \
    ${names[@]+"${names[@]}"} >> "$work/log" 2>&1; then
  ok "a consumer on the class path gets java.time's answers"
else
  fail "the consumer on the class path:"
fi
show

if "$JAVAC" --release "$RELEASE" --module-path "$jar" -d "$work/modulepath" \
    "$work/src/module-info.java" "$work/src/consumer/Consumer.java" > "$work/log" 2>&1 \
  && consumer --module-path "$jar:$work/modulepath" -m consumer/consumer.Consumer "$MODULE" \
    ${names[@]+"${names[@]}"} >> "$work/log" 2>&1; then
  ok "a consumer module that requires $MODULE gets java.time's answers"
else
  fail "the consumer on the module path:"
fi
show

if [ "$failures" -ne 0 ]; then
  echo "jar-check: $failures failed"
  exit 1
fi
echo "jar-check: passed"
