/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * The {@code java.time} API on the Java Vector API.
 *
 * <p>The contract, which no version changes: for a zone's rules read on the running JVM, each
 * live lane of each method equals the result of the {@code java.time} method of the same name on
 * that lane's value, with that JVM's rules, to the nanosecond, and a call throws the exception
 * {@code java.time} throws when any live lane would. A value is {@code java.time}'s: the seconds
 * since the epoch and the nanosecond of the second, each a lane of a {@code LongVector}. The
 * layer below the API, the forms over steps and tables, holds the same inside the domain it was
 * given, and its micros and one-long arms equal it through their conversions. A lane that is not
 * live holds the first argument's bits. The library holds no time-zone data of its own: it reads
 * the rules of the JVM it runs in, so its answers move with that JVM's tzdb exactly as {@code
 * java.time}'s do.
 */
package io.github.vecbricks.vechrono;
