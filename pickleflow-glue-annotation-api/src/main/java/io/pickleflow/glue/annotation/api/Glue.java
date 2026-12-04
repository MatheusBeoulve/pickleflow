package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Optional marker on a class declaring {@link Step}, {@link Around}, {@link Observer}, {@link ParameterType},
 * {@link DataTableType}, {@link DocStringType} or {@link DefaultConverter} methods, or on a package of such classes.
 * Glue is found by those annotations alone; this one only says whether the glue may apply to the features of other
 * build modules. On a class, it overrides its package's.
 *
 * <pre>{@code
 * @Glue(visibility = Glue.Visibility.LIBRARY)
 * public class BrowserSteps {
 *
 *     @Given("the browser opens {string}")
 *     public void open(String url) { ... }
 * }
 * }</pre>
 *
 * <p>or, for every class of a package, in its {@code package-info.java}:</p>
 *
 * <pre>{@code
 * @Glue(visibility = Glue.Visibility.LIBRARY)
 * package com.example.browser;
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.PACKAGE})
public @interface Glue {

    /** Which features the glue may apply to. */
    enum Visibility {
        /** Only the features of the build module (artifact) the glue is compiled in. */
        PROJECT,
        /** Also the features of the build modules depending on that one, as reusable library glue. */
        LIBRARY
    }

    /**
     * @return which features the glue may apply to
     */
    Visibility visibility() default Visibility.PROJECT;
}
