package io.pickleflow.gherkin.api.dialect;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GherkinDialectsTest {

    private static final GherkinDialect PORTUGUESE = GherkinDialect.builder("pt", "Portuguese", "Português")
            .featureKeywords("Funcionalidade").givenKeywords("Dado").build();

    @Test
    void holdsSpanishAndPortugueseAmongTheBuiltInDialects() {
        assertThat(GherkinDialects.standard().find("es")).isEmpty();
        assertThat(GherkinDialects.standard().dialects()).containsExactly(GherkinDialect.ENGLISH);
        GherkinDialects standard = GherkinDialects.builtIn();
        assertThat(standard.find("es-ES")).contains(GherkinDialect.SPANISH);
        assertThat(standard.find("español")).contains(GherkinDialect.SPANISH);
        assertThat(standard.find("pt_BR")).contains(GherkinDialect.PORTUGUESE);
        assertThat(standard.find("Portuguese")).contains(GherkinDialect.PORTUGUESE);
    }

    @Test
    void alwaysHoldsEnglish() {
        assertThat(GherkinDialects.standard().find("en")).contains(GherkinDialect.ENGLISH);
        assertThat(GherkinDialects.standard().find("English")).contains(GherkinDialect.ENGLISH);
        assertThat(GherkinDialect.ENGLISH.defaultFeatureKeyword()).isEqualTo("Feature");
        assertThat(GherkinDialect.ENGLISH.defaultStepKeyword(StepKeyword.GIVEN)).isEqualTo("Given");
    }

    @Test
    void findsDialectsByCodeAliasAndRegion() {
        GherkinDialects dialects = GherkinDialects.standard().with(PORTUGUESE, "portugues");

        assertThat(dialects.find("pt")).contains(PORTUGUESE);
        assertThat(dialects.find("PT_br")).contains(PORTUGUESE);
        assertThat(dialects.find("portugues")).contains(PORTUGUESE);
        assertThat(dialects.find("fr")).isEmpty();
        assertThat(dialects.find(" ")).isEmpty();
        assertThat(dialects.dialects()).containsExactlyInAnyOrder(GherkinDialect.ENGLISH, PORTUGUESE);
    }

    @Test
    void letsADialectReplaceOneOfTheSameLanguage() {
        GherkinDialect british = GherkinDialect.builder("en", "English", "English").featureKeywords("Feature").build();
        GherkinDialects dialects = GherkinDialects.of(british);

        assertThat(dialects.find("en").orElseThrow().featureKeywords()).containsExactly("Feature");
        assertThat(dialects.find("english")).isEmpty();
        assertThat(dialects.dialects()).hasSize(1);
    }
}
