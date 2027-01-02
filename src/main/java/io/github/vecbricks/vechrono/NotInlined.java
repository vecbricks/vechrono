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
 * A class of loops over arrays that C2 is to compile each alone, and never into a caller. Its
 * methods are static, and nothing makes or throws an instance.
 *
 * <p>C2 stops inlining once what it compiles is past a limit. A loop that it takes into a caller
 * comes after all that is there before it: other loops, or the same method called twice. Where the
 * limit falls inside the loop, a form that the loop calls stays a call, whose vectors are objects.
 * Which methods C2 takes in depends on what it compiled first, so that may happen in some JVM
 * starts only, and then for as long as that code runs.
 *
 * <p>Java has no way to forbid it. But C2 takes no method of a {@code Throwable} into a method of
 * another class, so this is one. The cost is a call for each loop.
 *
 * <p>The method that calls a loop may still take it in, when it is itself what C2 compiles. C2 then
 * leaves each call from the loop to a method of the loop's own class. So a helper that takes or
 * returns a vector belongs outside that class, or its vectors are objects.
 */
@SuppressWarnings("serial")
abstract class NotInlined extends Throwable {

  NotInlined() {}
}
