package io.pickleflow.editor.intellij.java;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JavaPsiGlueUnitTest {

    @Test
    void coercesPrimitiveAndListAttributeValuesSafely() {
        assertThat(JavaPsiAnnotationHelper.stringOrEmpty("hello")).isEqualTo("hello");
        assertThat(JavaPsiAnnotationHelper.stringOrEmpty(42)).isEmpty();
        assertThat(JavaPsiAnnotationHelper.asBoolean(true, false)).isTrue();
        assertThat(JavaPsiAnnotationHelper.asBoolean("nope", true)).isTrue();
        assertThat(JavaPsiAnnotationHelper.asInt(7, 0)).isEqualTo(7);
        assertThat(JavaPsiAnnotationHelper.asInt(null, 3)).isEqualTo(3);
        assertThat(JavaPsiAnnotationHelper.asStringList(List.of("a", 1, "b"))).containsExactly("a", "b");
        assertThat(JavaPsiAnnotationHelper.asStringList("single")).containsExactly("single");
    }

    @Test
    void namesAStepMethodFromTheStepsWordsAsJavaDoes() {
        assertThat(JavaStepCreator.methodName(List.of("adds", "items", "weighing", "kg"))).isEqualTo("addsItemsWeighingKg");
        assertThat(JavaStepCreator.methodName(List.of("3", "items"))).isEqualTo("step3Items");
        assertThat(JavaStepCreator.methodName(List.of("default"))).isEqualTo("defaultStep");
        assertThat(JavaStepCreator.methodName(List.of())).isEqualTo("step");
    }

    @Test
    void mapsLiteralOffsetsAcrossEscapeSequences() {
        String literal = "\"a\\nb\\u0041x\"";

        assertThat(JavaAnnotationStrings.sourceOffsetInLiteral(literal, 1)).isEqualTo(2);
        assertThat(JavaAnnotationStrings.sourceOffsetInLiteral(literal, 2)).isEqualTo(4);
        assertThat(JavaAnnotationStrings.valueOffsetInLiteral(literal, 2)).isEqualTo(1);
        assertThat(JavaAnnotationStrings.valueOffsetInLiteral(literal, 4)).isEqualTo(2);
        assertThat(JavaAnnotationStrings.valueOffsetInLiteral(literal, 9)).isEqualTo(4);
    }
}
