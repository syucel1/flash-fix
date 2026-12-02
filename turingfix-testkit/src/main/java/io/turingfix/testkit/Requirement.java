package io.turingfix.testkit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Links a test to the requirement IDs it verifies (see docs/design/02-requirements.md).
 *
 * <p>The {@code requirementsReport} Gradle task scans for this annotation, so keep the IDs as
 * string literals.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Requirement {
  String[] value();
}
