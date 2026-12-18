package io.pickleflow.processor.api;

import io.pickleflow.platform.api.Configurer;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a {@code @Meta} tag annotation a configuration applied to the lifetimes of the nodes carrying the tag.
 *
 * <p>The named class is a public, concrete {@link io.pickleflow.platform.api.Configurer} with a public constructor
 * taking the tag annotation, or a public no-argument constructor. The configurer runs at the start of each matching
 * scope, before its arounds and children, with the scope's {@link io.pickleflow.platform.api.Execution}. It may use
 * the scope's lifetime to register objects, for example a {@code Configuration} or an application context.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.ANNOTATION_TYPE, ElementType.TYPE, ElementType.METHOD})
@Repeatable(ConfiguredBy.List.class)
public @interface ConfiguredBy {

    /**
     * @return the configurer class
     */
    Class<? extends Configurer> value();

    /**
     * @return ordering priority among the configurers of one scope (lower runs first)
     */
    int order() default 0;

    /** Container annotation for repeated {@code @ConfiguredBy} bindings. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.ANNOTATION_TYPE, ElementType.TYPE, ElementType.METHOD})
    @interface List {
        ConfiguredBy[] value();
    }
}
