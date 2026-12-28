package io.github.pickleflow.intellij.java;

import com.intellij.testFramework.fixtures.JavaCodeInsightTestFixture;

/**
 * Adds source stubs of the PickleFlow annotation and Gherkin model types the Java plugin reads, so tests run against
 * live PSI without the real jars.
 */
final class PickleFlowApiStubs {

    private PickleFlowApiStubs() {}

    static void add(JavaCodeInsightTestFixture fixture) {
        fixture.addClass("""
                package io.github.pickleflow.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface AliasFor {
                    Class<? extends Annotation> annotation() default Annotation.class;
                    String attribute() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.gherkin.model.tag;
                public enum MetaTarget { FEATURE, RULE, SCENARIO, EXAMPLES }
                """);
        fixture.addClass("""
                package io.github.pickleflow.gherkin.annotation.api;
                import io.github.pickleflow.gherkin.model.tag.MetaTarget;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface Meta {
                    String value() default "";
                    String[] aliases() default {};
                    String description() default "";
                    MetaTarget[] targets() default {
                        MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO, MetaTarget.EXAMPLES
                    };
                    MetaTarget[] required() default {};
                    boolean repeatable() default false;
                    String deprecatedReason() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.gherkin.model.step;
                public final class StepType {
                    public enum Kind { ANY, GIVEN, WHEN, THEN }
                    public enum PatternKind { EXPRESSION, REGEX }
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import io.github.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                public @interface Step {
                    String value() default "";
                    StepType.PatternKind patternKind() default StepType.PatternKind.EXPRESSION;
                    StepType.Kind kind() default StepType.Kind.ANY;
                    String description() default "";
                    String deprecated() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import io.github.pickleflow.annotation.api.AliasFor;
                import io.github.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.GIVEN)
                public @interface Given {
                    @AliasFor(annotation = Step.class) String value();
                    @AliasFor(annotation = Step.class) String description() default "";
                    @AliasFor(annotation = Step.class) String deprecated() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import io.github.pickleflow.annotation.api.AliasFor;
                import io.github.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.WHEN)
                public @interface When {
                    @AliasFor(annotation = Step.class) String value();
                    @AliasFor(annotation = Step.class) String deprecated() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface ParameterType {
                    String value();
                    String[] regexps();
                    int valueGroup() default 0;
                    String escape() default "";
                    String description() default "";
                    String example() default "";
                }
                """);

        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                public @interface DefaultConverter {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.PARAMETER)
                public @interface Transpose {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface DataTableType {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface DocStringType {
                    String[] value() default {};
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.PACKAGE})
                public @interface Glue {
                    enum Visibility { PACKAGE, PROJECT, LIBRARY }
                    Visibility visibility() default Visibility.PROJECT;
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.gherkin.model;
                public final class DataTable {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.gherkin.model;
                public final class DocString {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import io.github.pickleflow.annotation.api.AliasFor;
                import io.github.pickleflow.gherkin.model.step.StepType;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.THEN)
                public @interface Then {
                    @AliasFor(annotation = Step.class) String value();
                    @AliasFor(annotation = Step.class) String description() default "";
                    @AliasFor(annotation = Step.class) String deprecated() default "";
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                @Repeatable(Around.List.class)
                public @interface Around {
                    String scope();
                    int order() default 0;
                    @Retention(RetentionPolicy.RUNTIME)
                    @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
                    @interface List { Around[] value(); }
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.METHOD})
                public @interface Observer {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.METHOD, ElementType.PACKAGE, ElementType.ANNOTATION_TYPE})
                public @interface Where {
                    String value();
                }
                """);
        fixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Execution {
                    void proceed() throws Throwable;
                }
                """);
    }

    /** Adds {@code Configurer} and {@code @ConfiguredBy}, which configure the lifetimes of the nodes they bind to. */
    static void addConfigurers(JavaCodeInsightTestFixture fixture) {
        fixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Configurer {}
                """);
        fixture.addClass("""
                package io.github.pickleflow.platform.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @Target({ElementType.ANNOTATION_TYPE, ElementType.TYPE, ElementType.METHOD})
                @Repeatable(ConfiguredBy.List.class)
                public @interface ConfiguredBy {
                    Class<? extends io.github.pickleflow.platform.api.Configurer> value();
                    int order() default 0;
                    String[] exclusive() default {};
                    String[] exclusiveOnClass() default {};
                    String[] unsupported() default {};
                    String[] managed() default {};
                    @Retention(RetentionPolicy.CLASS)
                    @Target({ElementType.ANNOTATION_TYPE, ElementType.TYPE, ElementType.METHOD})
                    @interface List { ConfiguredBy[] value(); }
                }
                """);
    }
}
