package io.github.pickleflow.gherkin.writer;

import io.github.pickleflow.gherkin.model.Comment;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.parser.GherkinParserTest;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinWriterTest {

    private final GherkinParser parser = new GherkinParser(GherkinParserTest.DIALECTS);
    private final GherkinWriter writer = new GherkinWriter(GherkinParserTest.DIALECTS);

    @Test
    void aDescriptionReadsAsWrittenAndWritesBackUnderItsHeader() {
        String text = """
                Feature: Paying
                    As a shopper  \s
                      I pay
                 \s
                    by card

                  Scenario: Card
                    Given a card
                """;
        Feature feature = parser.read(text, null).get(0);

        assertThat(feature.description()).isEqualTo("    As a shopper   \n      I pay\n  \n    by card");
        assertThat(writer.write(feature)).contains("Feature: Paying\n  As a shopper\n    I pay\n\n  by card\n");
        assertThat(parser.read(writer.write(feature), null).get(0).description())
                .isEqualTo("  As a shopper\n    I pay\n\n  by card");
    }

    @Test
    void writesTheCompleteExampleBack() {
        Feature feature = parser.read(GherkinParserTest.CHECKOUT, null).get(0);
        String expected = GherkinParserTest.CHECKOUT.replace(
                "@Owner(\n  team = \"checkout-core\",\n  slack = \"#payments-alerts\",\n  tier = 1\n)",
                "@Owner(team = \"checkout-core\", slack = \"#payments-alerts\", tier = 1)");
        assertThat(writer.write(feature)).isEqualTo(expected);
    }

    @Test
    void formatsAndReadsBackTheSame() {
        String messy = """
                # top
                @smoke   @fast
                Feature:   Messy
                  Rule: R
                    Scenario Outline: Row <n>
                      # before the step
                      Given value <n>
                        |x|longer|
                        |a\\|b|c|
                      Examples:
                      |n|
                      |1|
                """;
        String written = writer.write(parser.read(messy, null).get(0));
        assertThat(written).isEqualTo("""
                # top
                @smoke @fast
                Feature: Messy

                  Rule: R

                    Scenario Outline: Row <n>
                      # before the step
                      Given value <n>
                        | x    | longer |
                        | a\\|b | c      |

                      Examples:
                        | n |
                        | 1 |
                """);
        assertThat(writer.write(parser.read(written, null).get(0))).isEqualTo(written);
    }

    @Test
    void escapesCarriageReturnsInTableCells() {
        StepNode step = StepNode.builder()
                .keyword(StepKeyword.GIVEN)
                .text("values:")
                .dataTable(DataTable.of(List.of(List.of("a\rb", "plain"))))
                .build();
        Feature feature = Feature.builder().name("CR").addScenario(
                Scenario.builder().name("Carriage return").addStep(step).build()).build();

        String written = writer.write(feature);

        assertThat(written).contains("a\\rb");
        assertThat(writer.write(parser.read(written, null).get(0))).isEqualTo(written);
    }

    @Test
    void addsTheHeadersAFeatureNeedsAndWrapsLongTags() {
        Map<String, Object> owner = new LinkedHashMap<>();
        owner.put("team", "a-team-with-a-rather-long-name-indeed");
        owner.put("slack", "#a-channel-with-a-long-name-as-well");
        owner.put("tier", 1);
        Feature feature = Feature.builder().language("pt").extended(true).name("Pagamento")
                .addTag(Tag.of("Owner", owner))
                .addScenario(Scenario.builder().name("Aprovado").addStep(StepNode.given("um carrinho")).build())
                .build();
        String written = writer.write(feature);
        assertThat(written).isEqualTo("""
                # extended: true
                # language: pt
                @Owner(
                  team = "a-team-with-a-rather-long-name-indeed",
                  slack = "#a-channel-with-a-long-name-as-well",
                  tier = 1
                )
                Funcionalidade: Pagamento

                  Cenário: Aprovado
                    Dado um carrinho
                """);
        assertThat(parser.read(written, null).get(0).tags()).isEqualTo(feature.tags());
    }

    @Test
    void writesSeveralFeaturesOfOneFile() {
        String file = """
                Feature: One

                  Scenario: A
                    Given a

                # language: pt
                Funcionalidade: Dois

                  Cenário: B
                    Dado b
                """;
        List<Feature> features = parser.read(file, null);
        assertThat(writer.write(features)).isEqualTo(file);
    }

    @Test
    void writesFeaturesWithAnnotationTagsAsExtended() {
        Feature built = Feature.builder().name("Built").tags(List.of(Tag.of("Retry", 3), Tag.of("smoke")))
                .addScenario(Scenario.builder().name("s").build()).build();
        String written = writer.write(built);

        assertThat(built.extended()).isFalse();
        assertThat(written).startsWith("# extended: true\n@Retry(3)\n@smoke\nFeature: Built");
        assertThat(parser.read(written, null).get(0).tags()).isEqualTo(built.tags());

        Feature contradicted = parser.read("# extended: false\nFeature: Old\n", null).get(0).toBuilder()
                .tags(List.of(Tag.of("Owner", "core"))).build();
        String rewritten = writer.write(contradicted);
        assertThat(rewritten).startsWith("# extended: true\n").doesNotContain("extended: false");
        assertThat(parser.read(rewritten, null).get(0).tags()).containsExactly(Tag.of("Owner", "core"));

        Feature plain = Feature.builder().name("Plain").build();
        Feature nested = Feature.builder().name("Nested").addRule(Rule.builder().name("r")
                .addScenario(Scenario.builder().name("s").addExamples(Examples.builder()
                        .tags(List.of(Tag.of("E", 1))).headers("a").addRow("1").build()).build()).build()).build();
        assertThat(writer.write(List.of(plain, nested))).contains("Feature: Plain\n\n# extended: true\nFeature: Nested");
    }

    @Test
    void keepsTheOrderOfTags() {
        Feature feature = parser.read("# extended: true\n@Retry(3) @smoke @fast @Epic(\"x\") @wip\nFeature: x\n", null).get(0);
        String written = writer.write(feature);

        assertThat(written).contains("@Retry(3)\n@smoke @fast\n@Epic(\"x\")\n@wip\nFeature: x");
        assertThat(parser.read(written, null).get(0).tags()).isEqualTo(feature.tags());
    }

    @Test
    void refusesFeaturesThatWouldReadBackDifferently() {
        Scenario.Builder scenario = Scenario.builder().name("s");
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x")
                .addScenario(Scenario.builder().name("a\nb").build()).build()))
                .isInstanceOf(GherkinException.class).hasMessageContaining("scenario name");
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x\r").build()))
                .isInstanceOf(GherkinException.class).hasMessageContaining("feature name");
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x").addScenario(scenario.addStep(StepNode.builder()
                .keyword(StepKeyword.GIVEN).text("a\nb").build()).build()).build()))
                .isInstanceOf(GherkinException.class).hasMessageContaining("step 'Given a");
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x")
                .comments(List.of(new Comment("two\nlines", 1))).build()))
                .isInstanceOf(GherkinException.class).hasMessageContaining("comment");
        for (String line : List.of("Given prose", "* prose", "@tagged", "| a |", "# remark", "\"\"\"", "```", "Scenario: inside",
                "Examples: inside")) {
            assertThatThrownBy(() -> writer.write(Feature.builder().name("x").description("Fine\n" + line).build()))
                    .as(line).isInstanceOf(GherkinException.class).hasMessageContaining("description line");
        }
        assertThat(writer.write(
                Feature.builder().name("x").description("Givens are fine\nScenario names too\n\n  indented").build()))
                .contains("  Givens are fine\n  Scenario names too\n\n    indented");
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x").description("Scenarios: an Examples keyword").build()))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> writer.write(Feature.builder().name("x").extended(true)
                .tags(List.of(Tag.of("Retry(3)"))).build()))
                .isInstanceOf(GherkinException.class).hasMessageContaining("@Retry(3)");
        assertThat(writer.write(Feature.builder().name("x").tags(List.of(Tag.of("Retry(3)"))).build()))
                .startsWith("@Retry(3)\nFeature: x");
    }
}
