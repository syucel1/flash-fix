package io.turingfix.testkit;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.turingfix.core.HotPath;
import java.util.Set;

/**
 * ArchUnit rules for classes annotated with {@link HotPath}.
 *
 * <p>Static checks only catch the obvious stuff (boxing, StringBuilder, String.format, locks).
 * String concatenation compiles to invokedynamic and slips past ArchUnit, which is one of the
 * reasons the allocation tests and Epsilon runs exist.
 */
public final class HotPathRules {

  private static final Set<String> BOXES =
      Set.of(
          "java.lang.Integer",
          "java.lang.Long",
          "java.lang.Short",
          "java.lang.Byte",
          "java.lang.Character",
          "java.lang.Double",
          "java.lang.Float",
          "java.lang.Boolean");

  public static final ArchRule NO_BOXING =
      noClasses()
          .that()
          .areAnnotatedWith(HotPath.class)
          .should(callBoxingValueOf())
          .because("boxing allocates on the hot path");

  public static final ArchRule NO_STRING_BUILDING =
      noClasses()
          .that()
          .areAnnotatedWith(HotPath.class)
          .should()
          .callMethod(String.class, "format", String.class, Object[].class)
          .orShould()
          .callConstructorWhere(constructorOf(StringBuilder.class))
          .because("strings allocate; write ASCII bytes instead");

  public static final ArchRule NO_LOCKS =
      noClasses()
          .that()
          .areAnnotatedWith(HotPath.class)
          .should()
          .dependOnClassesThat()
          .resideInAPackage("java.util.concurrent.locks..")
          .because("shard threads never block");

  private HotPathRules() {}

  public static void checkAll(JavaClasses classes) {
    NO_BOXING.check(classes);
    NO_STRING_BUILDING.check(classes);
    NO_LOCKS.check(classes);
  }

  private static DescribedPredicate<JavaConstructorCall> constructorOf(Class<?> owner) {
    return DescribedPredicate.describe(
        "new " + owner.getSimpleName() + "()", call -> call.getTargetOwner().isEquivalentTo(owner));
  }

  private static ArchCondition<JavaClass> callBoxingValueOf() {
    return new ArchCondition<>("call a boxing valueOf()") {
      @Override
      public void check(JavaClass clazz, ConditionEvents events) {
        for (JavaMethodCall call : clazz.getMethodCallsFromSelf()) {
          if (call.getName().equals("valueOf") && BOXES.contains(call.getTargetOwner().getName())) {
            events.add(SimpleConditionEvent.violated(call, call.getDescription()));
          }
        }
      }
    };
  }
}
