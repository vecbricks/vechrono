/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

/**
 * The planted-fault switch: proof that a check can fail. Every check must catch a known fault
 * planted in the code it tests (PLAN.md, "Testing"): a threshold one second off, a comparison
 * that is strict where it must not be, an offset with the wrong sign.
 *
 * <p>A form reads each of its faults once, through {@link #is}, into a {@code static final}
 * constant of its own class and tests that constant at the point it would go wrong; fault names
 * are {@code <form>.<what>}. The vector body then holds no call, and with no fault planted the
 * constant is {@code false} and the JIT compiles the faulty branch away.
 *
 * <p>The planted fault is read once, when this class loads, from the system property {@code
 * vechrono.fault}. So a fault is tested in a JVM of its own: {@code pom.xml} runs the normal suite
 * with no fault, then one forked surefire execution per fault with {@code
 * -Dvechrono.fault=<name>}, which runs only the tests tagged {@code fault}.
 *
 * <p>This class is in the shipped jar, so a JVM started with the property gets wrong results. The
 * property is for this project's tests only: it and the fault names are no part of the API, and
 * any release may change them. Loading this class with a fault planted prints one warning to
 * {@code System.err}, so that such a JVM does not go unnoticed.
 */
final class Faults {

  /** The fault planted in this JVM, or null. */
  private static final String PLANTED = System.getProperty("vechrono.fault");

  static {
    if (PLANTED != null) {
      System.err.println("WARNING: vechrono: fault " + PLANTED + " is planted by -Dvechrono.fault;"
          + " its methods may return wrong results. The property is for vechrono's own tests.");
    }
  }

  private Faults() {}

  /** Whether the fault {@code name} is planted in this JVM. A form calls this once per fault. */
  static boolean is(String name) {
    return PLANTED != null && PLANTED.equals(name);
  }

  /** The fault planted in this JVM, or null when none is. */
  static String planted() {
    return PLANTED;
  }
}
