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
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import jdk.incubator.vector.LongVector;

/**
 * The calendar sums, each with its {@code java.time} definition and, for those of {@link
 * #OF_VECTORS}, its forms in the shapes, found by their names, since there are six for each.
 */
enum CalendarSum {
  PLUS_DAYS("plusDays", ChronoUnit.DAYS, LocalDateTime::plusDays),
  PLUS_MONTHS("plusMonths", ChronoUnit.MONTHS, LocalDateTime::plusMonths),
  PLUS_YEARS("plusYears", ChronoUnit.YEARS, LocalDateTime::plusYears),
  PLUS_WEEKS("plusWeeks", ChronoUnit.WEEKS, LocalDateTime::plusWeeks),
  MINUS_DAYS("minusDays", ChronoUnit.DAYS, LocalDateTime::minusDays),
  MINUS_WEEKS("minusWeeks", ChronoUnit.WEEKS, LocalDateTime::minusWeeks),
  MINUS_MONTHS("minusMonths", ChronoUnit.MONTHS, LocalDateTime::minusMonths),
  MINUS_YEARS("minusYears", ChronoUnit.YEARS, LocalDateTime::minusYears);

  /** The sums that {@link VChrono} has. The types over arrays that have sums have them all. */
  static final List<CalendarSum> OF_VECTORS = List.of(PLUS_DAYS, PLUS_MONTHS, PLUS_YEARS);

  /** Their forms, by the name and the type of the amount. */
  private static final Map<String, Method> FORMS = findForms();

  /** A {@code LocalDateTime} and an amount. */
  interface Definition {
    LocalDateTime of(LocalDateTime local, long amount);
  }

  final String method;
  final ChronoUnit unit;
  final Definition definition;

  CalendarSum(String method, ChronoUnit unit, Definition definition) {
    this.method = method;
    this.unit = unit;
    this.definition = definition;
  }

  /** What the amounts of the sum are called in its refusals. */
  String amountName() {
    return unit.toString().toLowerCase(Locale.ROOT);
  }

  /**
   * {@code java.time}'s first word, or null where it throws or the shape's long cannot hold it. The
   * second word, here the greatest that there is, must stay, since the sums have no form for it.
   */
  Long of(Shape shape, long first, long amount) {
    try {
      Pair sum = Pair.of(definition.of(local(shape, first), amount));
      if (shape.second(sum) != shape.nanosPerUnit - 1) {
        throw new IllegalStateException(this + " changed the second word: " + sum);
      }
      return shape.first(sum);
    } catch (DateTimeException | ArithmeticException e) {
      return null;
    }
  }

  /** {@code LocalDate}'s method of the same name. */
  LocalDate of(LocalDate date, long amount) {
    try {
      return (LocalDate) invoke(LocalDate.class.getMethod(method, long.class), date, amount);
    } catch (NoSuchMethodException e) {
      throw new AssertionError(method, e);
    }
  }

  /** The amount that takes {@code from} to within a unit of {@code to}. */
  long between(Shape shape, long from, long to) {
    long amount = unit.between(local(shape, from), local(shape, to));
    return method.startsWith("minus") ? -amount : amount;
  }

  /** As the other, between two epoch days. */
  long between(long from, long to) {
    long amount = unit.between(LocalDate.ofEpochDay(from), LocalDate.ofEpochDay(to));
    return method.startsWith("minus") ? -amount : amount;
  }

  private static LocalDateTime local(Shape shape, long first) {
    return shape.pair(first, shape.nanosPerUnit - 1).local();
  }

  /** The form with an amount for each lane. */
  LongVector run(Shape shape, LongVector x, LongVector amount) {
    return call(shape, LongVector.class, x, amount);
  }

  /** The form with one amount. */
  LongVector run(Shape shape, LongVector x, long amount) {
    return call(shape, long.class, x, amount);
  }

  private LongVector call(Shape shape, Class<?> type, LongVector x, Object amount) {
    return (LongVector) invoke(FORMS.get(name(shape) + type), null, x, amount);
  }

  /**
   * The method of the type over arrays, with a {@code Long} or a {@code long[]} of amounts. A null
   * bitmap or result is not passed.
   */
  LocalDateTimeVector run(
      LocalDateTimeVector in, Object amount, long[] valid, LocalDateTimeVector to) {
    return (LocalDateTimeVector) overArrays(in, amount, valid, to);
  }

  /** As the other, of the dates. */
  LocalDateVector run(LocalDateVector in, Object amount, long[] valid, LocalDateVector to) {
    return (LocalDateVector) overArrays(in, amount, valid, to);
  }

  private Object overArrays(Object in, Object amount, long[] valid, Object to) {
    var types = new ArrayList<Class<?>>();
    types.add(amount instanceof Long ? long.class : long[].class);
    if (valid != null) {
      types.add(long[].class);
    }
    if (to != null) {
      types.add(to.getClass());
    }
    try {
      return invoke(in.getClass().getMethod(method, types.toArray(Class<?>[]::new)), in,
          Stream.of(amount, valid, to).filter(Objects::nonNull).toArray());
    } catch (NoSuchMethodException e) {
      throw new AssertionError(method, e);
    }
  }

  private static Object invoke(Method form, Object receiver, Object... arguments) {
    try {
      return form.invoke(receiver, arguments);
    } catch (InvocationTargetException e) {
      if (e.getCause() instanceof RuntimeException thrown) {
        throw thrown;
      }
      throw new AssertionError(form.toString(), e.getCause());
    } catch (IllegalAccessException e) {
      throw new AssertionError(form.toString(), e);
    }
  }

  private String name(Shape shape) {
    return method + switch (shape) {
      case SECONDS -> "";
      case MICROS -> "Micros";
      case NANOS -> "Nanos";
    };
  }

  private static Map<String, Method> findForms() {
    var found = new HashMap<String, Method>();
    for (CalendarSum sum : OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        for (Class<?> type : List.of(long.class, LongVector.class)) {
          try {
            found.put(sum.name(shape) + type,
                VChrono.class.getMethod(sum.name(shape), LongVector.class, type));
          } catch (NoSuchMethodException e) {
            throw new AssertionError(sum.name(shape), e);
          }
        }
      }
    }
    return found;
  }
}
