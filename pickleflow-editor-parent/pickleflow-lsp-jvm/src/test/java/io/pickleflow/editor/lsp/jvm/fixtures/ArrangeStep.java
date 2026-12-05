package io.pickleflow.editor.lsp.jvm.fixtures;

import io.pickleflow.annotation.api.AliasFor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Multi-hop composed {@link ArrangeBase} annotation fixture using {@link AliasFor}. */
@ArrangeBase(detail = "Composed arrange step")
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ArrangeStep {

    @AliasFor(annotation = ArrangeBase.class, attribute = "pattern")
    String value();
}
