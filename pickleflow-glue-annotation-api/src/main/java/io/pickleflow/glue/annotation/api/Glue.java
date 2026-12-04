package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Optional marker on a class declaring {@link Step}, {@link Around}, {@link Observer}, {@link ParameterType},
 * {@link DataTableType}, {@link DocStringType} or {@link DefaultConverter} methods. Glue is found by those annotations
 * alone; this one only says whether the class's glue may apply to the features of other build modules.
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Glue {

    /** Which features the class's glue may apply to. */
    enum Visibility {
        /** Only the features of the build module (artifact) the class is compiled in. */
        PROJECT,
        /** Also the features of the build modules depending on that one, as reusable library glue. */
        LIBRARY
    }

    /**
     * @return which features the class's glue may apply to
     */
    Visibility visibility() default Visibility.PROJECT;
}
