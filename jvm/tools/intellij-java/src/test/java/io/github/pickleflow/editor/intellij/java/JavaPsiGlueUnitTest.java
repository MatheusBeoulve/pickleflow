package io.github.pickleflow.editor.intellij.java;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JavaPsiGlueUnitTest {

    @Test
    void coercesStringAttributeValuesSafely() {
        assertThat(UastAnnotationReader.stringOrEmpty("hello")).isEqualTo("hello");
        assertThat(UastAnnotationReader.stringOrEmpty(42)).isEmpty();
        assertThat(UastAnnotationReader.stringOrEmpty(null)).isEmpty();
    }

    @Test
    void namesAStepMethodFromTheStepsWordsAsJavaDoes() {
        assertThat(JavaStepCreator.methodName(List.of("adds", "items", "weighing", "kg"))).isEqualTo("addsItemsWeighingKg");
        assertThat(JavaStepCreator.methodName(List.of("3", "items"))).isEqualTo("step3Items");
        assertThat(JavaStepCreator.methodName(List.of("default"))).isEqualTo("defaultStep");
        assertThat(JavaStepCreator.methodName(List.of())).isEqualTo("step");
    }
}
