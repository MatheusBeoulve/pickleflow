package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Optional marker on a class declaring {@link Step}, {@link Around}, {@link Observer}, {@link ParameterType},
 * {@link DataTableType}, {@link DocStringType} or {@link DefaultConverter} methods, or on a package of such classes.
 * Glue is found by those annotations alone; this one only says whether those glue methods and converters apply to
 * features in the same package, across the build module, or in downstream build modules ({@link Visibility#PACKAGE}
 * limits them to features in the same package within the current build module, {@link Visibility#PROJECT} by default
 * limits them to the current build module, and {@link Visibility#LIBRARY} exposes them to dependent modules). A
 * {@code @Glue} annotation on a nested class overrides its enclosing class, which overrides its
 * {@code package-info.java}, which overrides the default {@link Visibility#PROJECT}. By contrast,
 * {@link io.github.pickleflow.gherkin.annotation.api.Meta @Meta} tag schema annotations are always visible across the
 * classpath and libraries regardless of {@code @Glue}.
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
        /** Only the features in the same package within the build module (artifact) the glue is compiled in. */
        PACKAGE,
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
