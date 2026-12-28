package io.github.pickleflow.intellij.java;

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

    @Test
    void namesAStepMethodAvoidingEachLanguagesKeywords() {
        assertThat(JavaStepCreator.methodName(List.of("object"), GlueSourceText.Language.KOTLIN))
                .isEqualTo("objectStep");
        assertThat(JavaStepCreator.methodName(List.of("object"), GlueSourceText.Language.JAVA)).isEqualTo("object");
        assertThat(JavaStepCreator.methodName(List.of("def"), GlueSourceText.Language.GROOVY)).isEqualTo("defStep");
        assertThat(JavaStepCreator.methodName(List.of("default"), GlueSourceText.Language.GROOVY))
                .isEqualTo("defaultStep");
    }

    @Test
    void writesAStepPatternAsALiteralOfEachLanguage() {
        String pattern = "I pay $5 for \"it\"'s \\ price";
        assertThat(GlueSourceText.Language.JAVA.literal(pattern)).isEqualTo("\"I pay $5 for \\\"it\\\"'s \\\\ price\"");
        assertThat(GlueSourceText.Language.KOTLIN.literal(pattern))
                .isEqualTo("\"I pay \\$5 for \\\"it\\\"'s \\\\ price\"");
        assertThat(GlueSourceText.Language.GROOVY.literal(pattern))
                .isEqualTo("'I pay $5 for \"it\"\\'s \\\\ price'");
    }

    @Test
    void readsTheNameAnAnnotationIsWrittenWith() {
        assertThat(GlueSourceText.annotationName("@Glue(visibility = Glue.Visibility.PACKAGE)")).isEqualTo("Glue");
        assertThat(GlueSourceText.annotationName("@a.b.Given")).isEqualTo("a.b.Given");
    }
}
