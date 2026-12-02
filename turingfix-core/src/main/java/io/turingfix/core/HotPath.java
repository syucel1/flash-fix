package io.turingfix.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks code that runs per message on a shard thread.
 *
 * <p>Anything annotated with this is checked by the architecture tests: no allocation outside
 * constructors, no boxing, no capturing lambdas, no string concatenation, no locks. If you need to
 * break one of those rules, the code does not belong on the hot path.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface HotPath {}
