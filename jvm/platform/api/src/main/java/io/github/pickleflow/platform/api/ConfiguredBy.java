package io.github.pickleflow.platform.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a {@code @Meta} tag annotation a configuration applied to the lifetimes of the nodes carrying the tag.
 *
 * <p>The named class is a public, concrete {@link Configurer} with a public constructor
 * taking the tag annotation, or a public no-argument constructor. The configurer runs at the start of each matching
 * scope, before its arounds and children, with the scope's {@link ConfigurationScope}. It
 * may use the scope's lifetime to register objects, for example a {@code Configuration} or an application context,
 * and hands what it opens to the lifetime's {@code onClose} to have it closed when the scope ends. The scope's
 * descendants see what it registers. A configurer is made once for each scope it applies to, when the run builds
 * its tree, and that one runs again for each attempt of a retried scope; one that cannot be made fails the build of
 * the run, before anything runs.</p>
 *
 * <p>Without a tag, it binds by query: on a class or method, with the {@code @Where} filters that apply there, the
 * configurer runs for each matching scenario. On a class, one with a public constructor taking a {@link Class} is
 * made with that class, which it reads its configuration from, such as a framework's test annotations; otherwise,
 * and on a method, it needs a public no-argument constructor. On an annotation that is not a tag, it is composed: it
 * binds wherever that annotation is used, as if declared there, and declaring the annotation alone binds
 * nothing.</p>
 *
 * <p>{@link #exclusive()} names what belongs on the class it is made with alone, as mocks belong on a test class;
 * {@link #exclusiveOnClass()}, what belongs there alone where it annotates a class, as the properties of a test's
 * context do; {@link #unsupported()}, what works only on objects the framework makes, which glue is not unless
 * {@link #managed()} marks its class.</p>
 *
 * <pre>{@code
 * @ConfiguredBy(ShopContextConfigurer.class)
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target(ElementType.TYPE)
 * public @interface ShopScenarios {
 * }
 *
 * @ShopScenarios                 // ShopContextConfigurer is made with OrderSteps.class
 * @Where("@orders")              // for the scenarios tagged @orders
 * public class OrderSteps { ... }
 * }</pre>
 *
 * <p>A {@link ContextConfigurer} gives a scenario its context, and a scenario has one: see there how one is chosen
 * when several apply.</p>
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

    /**
     * The annotations, by binary name, only the class the configurer is made with may carry, on itself, its fields
     * or its methods, such as a framework's mock annotations that only a test class may declare. Other glue carrying
     * one is an error of the build. It applies where the configurer is made with a {@link Class}.
     *
     * @return binary names of annotations
     */
    String[] exclusive() default {};

    /**
     * The annotations, by binary name, only the class the configurer is made with may carry on itself, such as a
     * framework's annotations describing a test's context. Other glue carrying one on its class, directly or as a
     * meta-annotation of one it carries, is an error of the build; on fields and methods they may mean something
     * else, as injecting a property does. It applies where the configurer is made with a {@link Class}.
     *
     * @return binary names of annotations
     */
    String[] exclusiveOnClass() default {};

    /**
     * The annotations, by binary name, that work only on objects the framework makes itself, such as one the
     * framework overrides a method for: glue carrying one on itself, its fields or its methods is an error of the
     * build, the class the configurer is made with included, unless {@link #managed()} marks its class. It applies
     * where the configurer is made with a {@link Class}.
     *
     * @return binary names of annotations
     */
    String[] unsupported() default {};

    /**
     * The annotations, by binary name, marking a class the framework makes itself, such as a bean stereotype,
     * directly or as a meta-annotation of one the class carries: such glue may carry what {@link #unsupported()}
     * names.
     *
     * @return binary names of annotations
     */
    String[] managed() default {};

    /** Container annotation for repeated {@code @ConfiguredBy} bindings. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.ANNOTATION_TYPE, ElementType.TYPE, ElementType.METHOD})
    @interface List {
        ConfiguredBy[] value();
    }
}
