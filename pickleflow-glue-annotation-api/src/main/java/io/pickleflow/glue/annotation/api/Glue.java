package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Optional marker on a class declaring {@link Step}, {@link Around}, {@link Observer}, {@link ParameterType},
 * {@link DataTableType}, {@link DocStringType} or {@link DefaultConverter} methods. Glue is found by those annotations
 * alone; this one only says whether the class's glue may be bound by features of other modules.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Glue {

    /** Which features may bind the class's glue. */
    enum Visibility {
        /** Only the features of the class's own module. */
        PROJECT,
        /** Also the features of modules depending on the class, as reusable library glue. */
        LIBRARY
    }

    /**
     * @return which features may bind the class's glue
     */
    Visibility _visibility() default Visibility.PROJECT;
}
