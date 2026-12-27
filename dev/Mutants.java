/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClasspathRoots;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.w3c.dom.Element;

/**
 * Runs every test on each of a list of changed classes, and lists the changes that no test notices:
 * the second half of {@code dev/mutants.sh}. The list is one of two.
 *
 * <p>The survivors of PIT, for the scalar code. PIT runs on a change only the tests that reached
 * its code when nothing was changed, all in one JVM. There {@code Zones} and an entry keep what the
 * first test built, so the later tests do not reach the code that builds it, and PIT never tries
 * them. Its survivors are candidates.
 *
 * <p>Or the vector code with one token changed by {@link #TOKENS}. PIT sees calls there and changes
 * little that matters: no comparison, no shift, no choice among eight steps.
 *
 * <p>PIT also counts a change as detected when its JVM died or ran out of time. Every change that
 * no failed test speaks for is a candidate too, and here only a failed test counts: a change whose
 * tests ran out of time is listed as one, and a JVM that ended in any other way fails the run. A
 * test that ran out of memory has failed too, but JUnit throws that error on and reports no test.
 *
 * <p>The arguments are PIT's report or {@code --vector=<class>,...}, the file of reasons, the
 * number of JVMs at a time, and the options of each JVM. The exit status is 1 if a survivor has no
 * reason, or if a reason for one of the changed classes has no survivor.
 */
final class Mutants {

  private static final Path CLASSES = Path.of("target/classes");
  private static final Path TESTS = Path.of("target/test-classes");

  /** The exit status of a JVM in which a test failed; no JVM ends with it by itself. */
  private static final int FAILED = 42;

  /** What {@code run} returns for a JVM that was stopped, since its tests took too long. */
  private static final int NO_END = -1;

  /** The exit code of a run whose tests filled the heap. */
  private static final int NO_MEMORY = 43;

  private static final Path SOURCES = Path.of("src/main/java/io/github/vecbricks/vechrono");

  private static final String VECTOR = "--vector=";

  /** What a token of the vector code is changed to: a regular expression, and each new text. */
  private record Token(String pattern, String... to) {}

  private static final List<Token> TOKENS = List.of(
      new Token("\\bGE\\b", "GT"), new Token("\\bLT\\b", "LE"), new Token("\\bEQ\\b", "GE", "LE"),
      new Token("\\bASHR\\b", "LSHR"), new Token("\\bLSHR\\b", "ASHR"),
      new Token("\\.add\\(", ".sub("), new Token("\\.sub\\(", ".add("),
      new Token("\\.and\\(", ".or("), new Token("\\.min\\(", ".max("),
      new Token("\\.max\\(", ".min("),
      new Token("\\.add\\((\\w+), live\\)", ".add($1)"),
      new Token("\\w+\\.blend\\((\\w+), live\\)", "$1"),
      // The numbers of the steps.
      new Token("\\bs\\.lo(\\d)", "s.hi$1"), new Token("\\bs\\.hi(\\d)", "s.lo$1"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)0", "s.$11"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)1", "s.$12"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)2", "s.$13"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)3", "s.$14"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)4", "s.$15"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)5", "s.$16"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)6", "s.$17"),
      new Token("\\bs\\.(at|after|d|h|lo|hi)7", "s.$16"),
      // Which arm, and how many steps.
      new Token("count\\(\\) > 0", "count() > 2", "count() >= 0"),
      new Token("count\\(\\) == 8", "count() != 8", "count() > 0"),
      new Token("length\\(\\) == 2", "length() != 2"),
      new Token("\\b(ToLocal\\.)?X86 &&", "!$1X86 &&"),
      new Token("&& s\\.noMaskExact\\(\\)", ""),
      // Numbers.
      new Token("\\bat - 1\\b", "at", "at - 2"), new Token("\\.add\\(1\\)", ".add(2)"),
      new Token(", 32\\)", ", 31)", ", 33)"), new Token(", 63\\)", ", 62)"),
      new Token("Long\\.SIZE - 1", "Long.SIZE - 2"),
      new Token("(LSHL|LSHR), 1\\)", "$1, 2)"), new Token("Long\\.MIN_VALUE", "0"),
      new Token("words, 0,", "words, 1,"), new Token("words, 1,", "words, 0,"),
      new Token("offsetShift", "offsetShift + 1"), new Token("bucketShift", "bucketShift + 1"),
      new Token("< (ints\\.length\\(\\)|lanes)\\)", "< $1 - 1)"),
      new Token("NANOS_PER_SECOND\\)", "NANOS_PER_SECOND / 1000)"),
      new Token("NANOS_PER_MICRO\\)", "NANOS_PER_MICRO * 1000)"),
      // The estimate of SplitNanos: its shifts, its mask and its divisor.
      new Token("ASHR, 9\\)", "ASHR, 8)", "ASHR, 10)"),
      new Token("ASHR, 28\\)", "ASHR, 27)", "ASHR, 29)"),
      new Token("1L << 28", "1L << 27", "1L << 29"),
      new Token("\\.mul\\(0x1p28\\)", ".mul(0x1p27)"),
      new Token("/ 1_953_125", "/ 1_953_124", "/ 1_953_126"),
      new Token("\\.add\\(SHIFT\\)", ".sub(SHIFT)"),
      new Token("\\bUnit\\.SECONDS", "Unit.MICROS"), new Token("\\bUnit\\.MICROS", "Unit.SECONDS"),
      new Token("\\bUnit\\.NANOS", "Unit.SECONDS"));

  /** What is not changed: comments, imports, and what only a planted fault runs. */
  private static final Pattern LEFT_OUT = Pattern.compile("(?s)/\\*.*?\\*/|//[^\n]*|import [^\n]*"
      + "|private static final boolean [^;]*;|\\b[A-Z][A-Z_]{4,}\\s*\\?[^:]*:");

  /** The start of a method, also of a static one of a nested class. */
  private static final Pattern METHOD =
      Pattern.compile("(?m)^  (?:  (?=(?:public|private|static) ))?"
          + "(?:(?:public|private|static) )*[\\w<>\\[\\]]+ (\\w+)\\(");

  /** A change: where it is, PIT's name for its kind, and the text of its line. */
  private record Mutant(String file, String method, String kind, int line, String source,
      String what, Path dir) {

    /** What a reason names. The number of the line is no part of it, since it moves. */
    String key() {
      return file + "." + method + " " + kind + " | " + source;
    }
  }

  public static void main(String[] args) throws Exception {
    if (args[0].equals("--tests")) {
      tests();
      return;
    }
    var jvm = List.of(args).subList(3, args.length);
    if (run(jvm, null) != 0) {
      throw new IllegalStateException("the tests fail with nothing changed");
    }
    var candidates = new ArrayList<Mutant>();
    var files = new HashSet<String>();
    int all = args[0].startsWith(VECTOR)
        ? tokens(args[0].substring(VECTOR.length()).split(","), candidates, files)
        : survivorsOfPit(Path.of(args[0]), candidates, files);
    if (all == 0) {
      throw new IllegalStateException("nothing to change in " + args[0]);
    }
    var survivors = new ArrayList<Mutant>();
    try (var pool = Executors.newFixedThreadPool(Integer.parseInt(args[2]))) {
      var runs = pool.invokeAll(candidates.stream()
          .map(m -> (Callable<Integer>) () -> run(jvm, m.dir())).toList());
      for (int i = 0; i < candidates.size(); i++) {
        int status = runs.get(i).get();
        if (status == 0) {
          survivors.add(candidates.get(i));
        } else if (status == NO_END) {
          System.out.println("noticed only by its time: " + candidates.get(i).key());
        } else if (status == NO_MEMORY) {
          System.out.println("noticed only by its memory: " + candidates.get(i).key());
        }
      }
    }
    System.out.println(all + " changes: " + candidates.size() + " run on every test, "
        + survivors.size() + " not noticed");
    System.exit(report(survivors, reasons(Path.of(args[1]), files)) ? 0 : 1);
  }

  /** Adds PIT's survivors to {@code candidates}, and returns how many changes PIT made. */
  private static int survivorsOfPit(Path report, List<Mutant> candidates, Set<String> files)
      throws Exception {
    Map<String, Path> exported = exported(report.resolve("export"));
    var nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(report.resolve("mutations.xml").toFile()).getElementsByTagName("mutation");
    for (int i = 0; i < nodes.getLength(); i++) {
      var node = (Element) nodes.item(i);
      files.add(text(node, "sourceFile").replace(".java", ""));
      if (!node.getAttribute("status").equals("KILLED")) {
        candidates.add(mutant(node, exported));
      }
    }
    return nodes.getLength();
  }

  /** Adds a compiled class for each token that can be changed, and returns how many. */
  private static int tokens(String[] classes, List<Mutant> candidates, Set<String> files)
      throws IOException {
    for (String file : classes) {
      files.add(file);
      String text = Files.readString(SOURCES.resolve(file + ".java"));
      var code = new StringBuilder(text);
      LEFT_OUT.matcher(text).results().forEach(left -> {
        for (int i = left.start(); i < left.end(); i++) {
          code.setCharAt(i, text.charAt(i) == '\n' ? '\n' : ' ');
        }
      });
      for (Token token : TOKENS) {
        var found = Pattern.compile(token.pattern()).matcher(code);
        while (found.find()) {
          String was = found.group();
          for (String to : token.to()) {
            String is = was.replaceFirst(token.pattern(), to);
            candidates.add(changed(file, text, found.start(), was, is, candidates.size()));
          }
        }
      }
    }
    return candidates.size();
  }

  private static Mutant changed(String file, String text, int at, String was, String is, int n)
      throws IOException {
    Path dir = Files.createDirectories(Path.of("target/mutants/vector/" + n));
    Path source = dir.resolve(file + ".java");
    // The new operator may be one that the file does not import by its name.
    Files.writeString(source, (text.substring(0, at) + is + text.substring(at + was.length()))
        .replaceAll("(import static jdk.incubator.vector.VectorOperators)\\.\\w+;", "$1.*;"));
    int status = ToolProvider.getSystemJavaCompiler().run(null, OutputStream.nullOutputStream(),
        OutputStream.nullOutputStream(), "--add-modules", "jdk.incubator.vector", "-cp",
        CLASSES.toString(), "-d", dir.toString(), source.toString());
    int line = (int) text.substring(0, at).lines().count();
    String what = was + " to " + is;
    if (status != 0) {
      throw new IllegalStateException(file + ":" + line + " does not compile: " + what);
    }
    // A reason names the method of its change, and a field above the first method is in none.
    String method = METHOD.matcher(text.substring(0, at)).results()
        .reduce((a, b) -> b)
        .orElseThrow(() -> new IllegalStateException(
            file + ":" + line + " is in no method, so no reason could name it: " + what))
        .group(1);
    String lineOfSource = text.lines().skip(line - 1).findFirst().orElseThrow().strip();
    return new Mutant(file, method, was.strip() + ">" + is.strip(), line, lineOfSource, what, dir);
  }

  private static boolean report(List<Mutant> survivors, List<String> reasons) {
    var unused = new ArrayList<>(reasons);
    boolean good = true;
    for (Mutant m : survivors) {
      if (!unused.remove(m.key())) {
        good = false;
        System.out.println("no test and no reason: " + m.key() + "\n    line " + m.line() + ": "
            + m.what());
      }
    }
    for (String key : unused) {
      good = false;
      System.out.println("a reason for no survivor: " + key);
    }
    return good;
  }

  /** The survivors that the file has a reason for, of the classes that were changed; one a line. */
  private static List<String> reasons(Path file, Set<String> changed) throws IOException {
    var reasons = new ArrayList<String>();
    for (String line : Files.readAllLines(file)) {
      if (!line.isBlank() && !line.startsWith("#")
          && changed.contains(line.substring(0, line.indexOf('.')))) {
        reasons.add(line.strip());
      }
    }
    return reasons;
  }

  private static String text(Element node, String tag) {
    return node.getElementsByTagName(tag).item(0).getTextContent();
  }

  private static Mutant mutant(Element node, Map<String, Path> exported) throws IOException {
    String file = text(node, "sourceFile");
    int line = Integer.parseInt(text(node, "lineNumber"));
    String type = text(node, "mutatedClass");
    String source = Files.readAllLines(Path.of("src/main/java",
        type.substring(0, type.lastIndexOf('.')).replace('.', '/'), file)).get(line - 1).strip();
    String mutator = text(node, "mutator");
    Path dir = exported.get(id(type, text(node, "mutatedMethod"),
        text(node, "methodDescription"), text(node, "index"), mutator));
    if (dir == null) {
      throw new IllegalStateException("PIT exported no class for " + file + ":" + line);
    }
    String kind = mutator.substring(mutator.lastIndexOf('.') + 1).replace("Mutator", "");
    return new Mutant(file.replace(".java", ""), text(node, "mutatedMethod"), kind, line, source,
        text(node, "description"), classPath(dir));
  }

  /** PIT names the one file by the whole class; a class path needs its directories. */
  private static Path classPath(Path dir) throws IOException {
    Path root = Files.createTempDirectory(Path.of("target/mutants"), "class");
    try (var files = Files.list(dir)) {
      Path file = files.filter(f -> f.toString().endsWith(".class")).findFirst().orElseThrow();
      String name = file.getFileName().toString().replaceFirst("\\.class$", "");
      Path to = root.resolve(name.replace('.', '/') + ".class");
      Files.createDirectories(to.getParent());
      Files.copy(file, to);
    }
    return root;
  }

  private static String id(
      String type, String method, String signature, String index, String kind) {
    return "clazz=" + type + ", method=" + method + ", methodDesc=" + signature + "], indexes=["
        + index + "], mutator=" + kind + "]";
  }

  /** The directory of each class that PIT changed, by what it says of the change. */
  private static Map<String, Path> exported(Path root) throws IOException {
    var byId = new HashMap<String, Path>();
    List<Path> details;
    try (var files = Files.walk(root)) {
      details = files.filter(file -> file.endsWith("details.txt")).toList();
    }
    for (Path file : details) {
      String text = Files.readString(file);
      int from = text.indexOf("clazz=");
      byId.put(text.substring(from, text.indexOf("], filename=") + 1), file.getParent());
    }
    return byId;
  }

  /**
   * Runs every test, on the class in the directory {@code mutant} if not null: 0 if all pass,
   * {@link #FAILED} if one fails, {@link #NO_MEMORY} or {@link #NO_END}.
   */
  private static int run(List<String> jvm, Path mutant) throws Exception {
    var path = new ArrayList<String>();
    if (mutant != null) {
      path.add(mutant.toString());
    }
    path.addAll(List.of(TESTS.toString(), CLASSES.toString(),
        System.getProperty("java.class.path")));
    var command = new ArrayList<String>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.addAll(jvm);
    command.addAll(List.of("-cp", String.join(File.pathSeparator, path), "dev/Mutants.java",
        "--tests"));
    Path log = Files.createTempFile(Path.of("target/mutants"), "tests", ".log");
    Process process = new ProcessBuilder(command)
        .redirectErrorStream(true).redirectOutput(log.toFile()).start();
    if (!process.waitFor(10, TimeUnit.MINUTES)) {
      process.destroyForcibly().waitFor();
      return NO_END;
    }
    int status = process.exitValue();
    if (status != 0 && status != FAILED && status != NO_MEMORY) {
      throw new IllegalStateException(
          "the tests did not run to an end: exit " + status + ", see " + log + ", " + mutant + "\n"
              + Files.lines(log).limit(20).collect(Collectors.joining("\n")));
    }
    Files.delete(log);
    return status;
  }

  /** In a JVM of its own: every test but the planted faults', to the first that fails. */
  private static void tests() {
    var request = LauncherDiscoveryRequestBuilder.request()
        .selectors(selectClasspathRoots(Set.of(TESTS)))
        .filters(ClassNameFilter.includeClassNamePatterns(".*Test"),
            TagFilter.excludeTags("fault", "alone"))
        .build();
    var started = new AtomicBoolean();
    var passed = new int[1];
    var listener = new TestExecutionListener() {
      @Override
      public void executionStarted(TestIdentifier test) {
        started.compareAndSet(false, test.isTest());
      }

      @Override
      public void executionFinished(TestIdentifier test, TestExecutionResult result) {
        if (result.getStatus() == TestExecutionResult.Status.FAILED) {
          Runtime.getRuntime().halt(FAILED);
        }
        passed[0] += test.isTest() ? 1 : 0;
      }
    };
    try {
      LauncherFactory.create().execute(request, listener);
    } catch (OutOfMemoryError e) {
      // With no change the tests fit in the heap, whose size mutants.sh sets: the first run shows
      // it. So a full heap, or an array too large for one, is the change's work once a test has
      // started. Another shortage, as of threads, is the machine's and no answer of a test.
      if (started.get() && fullHeap(e)) {
        Runtime.getRuntime().halt(NO_MEMORY);
      }
      throw e;
    }
    Runtime.getRuntime().halt(passed[0] == 0 ? 3 : 0);
  }

  /** An error of a parallel stream's worker reaches the caller as a cause, with no message. */
  private static boolean fullHeap(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      String what = String.valueOf(t.getMessage());
      if (t instanceof OutOfMemoryError && (what.contains("heap space")
          || what.contains("GC overhead") || what.contains("array size"))) {
        return true;
      }
    }
    return false;
  }
}
