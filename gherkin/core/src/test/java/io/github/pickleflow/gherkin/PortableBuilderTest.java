package io.github.pickleflow.gherkin;

import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.writer.GherkinWriter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link DefaultGherkin#builder()} takes every part from the caller and discovers nothing. */
class PortableBuilderTest {

    private static final String TEXT = """
            Feature: Checkout

              @smoke
              Scenario Outline: Pays card <n>
                Given a cart

                Examples:
                  | n |
                  | 1 |
            """;

    @Test
    void readsWritesQueriesAndExpandsWithTheGivenParts() {
        Gherkin gherkin = DefaultGherkin.builder().build();

        Feature feature = gherkin.parse(TEXT, null).get(0);
        assertThat(gherkin.dialects()).isEqualTo(GherkinDialects.standard());
        assertThat(gherkin.write(List.of(feature))).isEqualTo(TEXT);
        assertThat(gherkin.scenarios(List.of(feature), "@smoke")).hasSize(1);
        Feature resolved = gherkin.expand(feature);
        assertThat(resolved.scenarios().get(0).name()).isEqualTo("Pays card 1");
        assertThat(gherkin.docStringLanguages()).isEqualTo(DocStringLanguages.none());
    }

    @Test
    void toBuilderStartsFromTheInstancesParts() {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .dialects(TestDialects.all())
                .build();
        DefaultGherkin gherkin = DefaultGherkin.builder()
                .vocabulary(vocabulary)
                .build();

        Gherkin derived = gherkin.toBuilder().build();

        assertThat(gherkin.vocabulary()).isEqualTo(vocabulary);
        assertThat(derived.vocabulary()).isEqualTo(vocabulary);
        assertThat(derived.dialects()).isEqualTo(TestDialects.all());
        assertThat(derived.parse(TEXT, null)).isEqualTo(gherkin.parse(TEXT, null));
        Feature resolved = derived.expand(derived.parse(TEXT, null).get(0));
        assertThat(resolved.scenarios().get(0).name()).isEqualTo("Pays card 1");
        assertThat(derived.docStringLanguages()).isEqualTo(DocStringLanguages.none());
    }

    @Test
    void appliesVocabularyDialects() {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .dialects(TestDialects.all())
                .build();
        Gherkin gherkin = DefaultGherkin.builder()
                .vocabulary(vocabulary)
                .build();

        String portuguese = """
                # language: pt
                Funcionalidade: Pagamento
                  Cenário: Paga cartão
                    Dado um carrinho
                """;
        Feature parsed = gherkin.parse(portuguese, null).get(0);

        assertThat(gherkin.dialects()).isEqualTo(TestDialects.all());
        assertThat(parsed.language()).isEqualTo("pt");
        assertThat(parsed.scenarios().get(0).name()).isEqualTo("Paga cartão");
    }

    @Test
    void formatsMessyAndBrokenText() {
        Gherkin gherkin = DefaultGherkin.builder().build();

        String messy = """
                Feature: Messy
                Scenario: S
                Given   a step
                |a|b|
                |long value|c|
                """;
        assertThat(gherkin.format(messy)).isEqualTo("""
                Feature: Messy

                  Scenario: S
                    Given a step
                      | a          | b |
                      | long value | c |
                """);

        String broken = "Feature: Broken\n  @Owner(\n  Scenario: S\n    | a\n";
        String formattedBroken = gherkin.format(broken);
        assertThat(formattedBroken).contains("Feature: Broken").contains("@Owner(").contains("Scenario: S");
    }

    @Test
    void writerRespectsFormatterOptions() {
        GherkinWriter writer = new GherkinWriter(
                GherkinDialects.standard(),
                DocStringLanguages.none(),
                GherkinFormatter.Options.DEFAULT.withIndent("    "));
        Feature feature = Feature.builder()
                .name("Styled")
                .addScenario(Scenario.builder().name("S").addStep(StepNode.given("a step")).build())
                .build();

        assertThat(writer.write(feature)).isEqualTo("""
                Feature: Styled

                    Scenario: S
                        Given a step
                """);
    }
}
