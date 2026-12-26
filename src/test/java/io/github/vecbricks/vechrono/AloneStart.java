/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Tag;
import org.opentest4j.TestAbortedException;

/**
 * Runs the tests tagged {@code alone} of the classes named, in a random order, as Surefire promises
 * none, and ends with 1 if one fails. {@code dev/alloc-starts.sh} starts it many times over, with
 * nothing else in the JVM.
 */
final class AloneStart {

  private AloneStart() {}

  public static void main(String[] args) throws ReflectiveOperationException {
    int ran = 0;
    boolean failed = false;
    var names = Arrays.asList(args);
    Collections.shuffle(names);
    for (String name : names) {
      Class<?> type = Class.forName("io.github.vecbricks.vechrono." + name);
      for (Method test : type.getDeclaredMethods()) {
        Tag tag = test.getAnnotation(Tag.class);
        if (tag == null || !tag.value().equals("alone")) {
          continue;
        }
        var made = type.getDeclaredConstructor();
        made.setAccessible(true);
        test.setAccessible(true);
        ran++;
        try {
          test.invoke(made.newInstance());
        } catch (InvocationTargetException e) {
          if (!(e.getCause() instanceof TestAbortedException)) {
            failed = true;
            System.out.println(name + "." + test.getName() + ": "
                + String.valueOf(e.getCause()).replace('\n', ' ') + ", in the order " + names);
          }
        }
      }
    }
    if (ran == 0) {
      throw new IllegalArgumentException("no test tagged alone");
    }
    System.exit(failed ? 1 : 0);
  }
}
