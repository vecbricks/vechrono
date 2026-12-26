/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Prints the display name of each test that fails. Surefire's reporters put it in the XML report
 * alone, and name a test in the console by its class and its method. JUnit finds this class by its
 * file in {@code META-INF/services}, which {@code junit-platform.properties} lets it read.
 */
public final class FailedTestName implements TestWatcher {

  @Override
  public void testFailed(ExtensionContext context, Throwable cause) {
    String name = context.getDisplayName();
    // One case of a parameterized test, whose own name is only its number and its arguments.
    ExtensionContext parent = context.getParent().orElseThrow();
    if (parent.getTestMethod().isPresent()) {
      name = parent.getDisplayName() + " " + name;
    }
    System.out.println("FAILED: " + name + " (" + context.getRequiredTestClass().getSimpleName()
        + "." + context.getRequiredTestMethod().getName() + ")");
  }
}
