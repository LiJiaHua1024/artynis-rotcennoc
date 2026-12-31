package io.github.lijiahua1024.rotcennoc.kernel.compat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Class-file marker attached to Mixin handler methods whose injector annotations were already
 * committed by {@link CompatRuleEngine}'s {@code retarget_injection} rule so late
 * {@link io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter} scans do not re-align
 * or revert them against vanilla bytecode.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface ArtynisCompatRetargeted {
    String[] value() default {};
}
