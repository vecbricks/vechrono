/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.jacoco.core.analysis.Analyzer;
import org.jacoco.core.analysis.CoverageBuilder;
import org.jacoco.core.analysis.ISourceFileCoverage;
import org.jacoco.core.tools.ExecFileLoader;

/** The lines of each source file that no test runs, or runs on some branches only. */
final class Coverage {

  private static final Pattern FAULT =
      Pattern.compile("boolean ([A-Z][A-Z0-9_]*) *=\\s*Faults\\.is");

  private Coverage() {}

  public static void main(String[] args) throws IOException {
    var run = new ExecFileLoader();
    run.load(new File(args[0]));
    if (run.getExecutionDataStore().getContents().isEmpty()) {
      throw new IOException(args[0] + " holds no run");
    }
    var classes = new CoverageBuilder();
    new Analyzer(run.getExecutionDataStore(), classes).analyzeAll(new File(args[1]));
    // JaCoCo counts a class that was built again since the run as one that never ran.
    if (!classes.getNoMatchClasses().isEmpty()) {
      throw new IOException("built again since the run, which has to be repeated: "
          + classes.getNoMatchClasses().stream().map(c -> c.getName()).sorted().toList());
    }
    List<String> left = Arrays.asList(args).subList(3, args.length);
    int gaps = 0;
    var files = classes.getSourceFiles().stream()
        .sorted((a, b) -> a.getName().compareTo(b.getName())).toList();
    for (ISourceFileCoverage file : files) {
      if (!left.contains(file.getName().replace(".java", ""))) {
        gaps += print(file, Path.of(args[2], file.getPackageName(), file.getName()));
      }
    }
    System.out.println(gaps + " lines with a gap; left out: " + String.join(", ", left)
        + ", and the lines of a planted fault");
  }

  private static int print(ISourceFileCoverage file, Path source) throws IOException {
    List<String> lines = Files.readAllLines(source);
    var faults = FAULT.matcher(String.join("\n", lines)).results().map(m -> m.group(1)).toList();
    int gaps = 0;
    for (int n = Math.max(1, file.getFirstLine()); n <= file.getLastLine(); n++) {
      var code = file.getLine(n).getInstructionCounter();
      var branches = file.getLine(n).getBranchCounter();
      String text = lines.get(n - 1).strip();
      boolean never = code.getTotalCount() > 0 && code.getCoveredCount() == 0;
      boolean fault = faults.stream().anyMatch(f -> text.matches(".*\\b" + f + "\\b.*"));
      if (fault || code.getMissedCount() == 0 && branches.getMissedCount() == 0) {
        continue;
      }
      gaps++;
      System.out.printf("%s:%d  %s  %s%n", file.getName(), n, never ? "never run"
          : branches.getMissedCount() == 0 ? "partly run"
          : branches.getCoveredCount() + " of " + branches.getTotalCount() + " branches", text);
    }
    return gaps;
  }
}
