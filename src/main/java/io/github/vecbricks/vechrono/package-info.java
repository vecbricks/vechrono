/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Batch forms of {@code java.time} on the Java Vector API.
 *
 * <p>The contract, which no version changes: for a zone's rules read on the running JVM, each
 * live lane of each function equals the result of the function's {@code java.time} definition
 * on that lane's argument, with that JVM's rules, to the nanosecond, for every lane inside the
 * domain of the steps or the table it was given. A value is two words, a lane of microseconds
 * since the epoch and a lane of the nanoseconds within the microsecond (0 to 999); the
 * one-long arm of a form gives the same value as {@code micros * 1000 + nanos}. A lane that is
 * not live holds the first argument's bits. The library holds no time-zone data of its own: it
 * reads the rules of the JVM it runs in, so its answers move with that JVM's tzdb exactly as
 * {@code java.time}'s do.
 */
package io.github.vecbricks.vechrono;
