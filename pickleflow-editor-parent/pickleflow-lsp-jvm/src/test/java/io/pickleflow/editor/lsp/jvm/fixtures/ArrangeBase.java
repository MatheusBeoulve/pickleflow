package io.pickleflow.editor.lsp.jvm.fixtures;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Step;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Base composed {@link Step} annotation fixture used to verify multi-hop {@link AliasFor} chaining. */
@Step(kind = StepType.Kind.GIVEN)
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
public @interface ArrangeBase {

    @AliasFor(annotation = Step.class, attribute = "value")
    String pattern() default "";

    @AliasFor(annotation = Step.class, attribute = "description")
    String detail() default "";
}
