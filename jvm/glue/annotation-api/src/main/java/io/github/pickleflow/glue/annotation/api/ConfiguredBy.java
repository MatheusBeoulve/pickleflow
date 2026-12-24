package io.github.pickleflow.glue.annotation.api;

import io.github.pickleflow.platform.api.Configurer;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a {@code @Meta} tag annotation a configuration applied to the lifetimes of the nodes carrying the tag.
 *
 * <p>The named class is a public, concrete {@link io.github.pickleflow.platform.api.Configurer} with a public constructor
 * taking the tag annotation, or a public no-argument constructor. The configurer runs at the start of each matching
 * scope, before its arounds and children, with the scope's {@link io.github.pickleflow.platform.api.ConfigurationScope}. It
 * may use the scope's lifetime to register objects, for example a {@code Configuration} or an application context,
 * and hands what it opens to the lifetime's {@code onClose} to have it closed when the scope ends. The scope's
 * descendants see what it registers. A configurer is made once for each scope it applies to, when the run builds
 * its tree, and that one runs again for each attempt of a retried scope; one that cannot be made fails the build of
 * the run, before anything runs.</p>
 *
 * <p>Without a tag, it binds by query: on a class or method, with the {@code @Where} filters that apply there, a
 * configurer with a public no-argument constructor runs for each matching scenario. On an annotation that is not a
 * tag, it is composed: it binds wherever that annotation is used, and declaring the annotation alone binds
 * nothing.</p>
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
