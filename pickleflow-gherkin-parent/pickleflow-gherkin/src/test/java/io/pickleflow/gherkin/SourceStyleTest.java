package io.pickleflow.gherkin;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.tag.TagSyntax;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The writer keeps the style of the source: canonical keywords, DocString fences and unquoted words. */
class SourceStyleTest {

    private static final Gherkin STANDARD = DefaultGherkin.standard();
    private static final Gherkin BUILT_IN = DefaultGherkin.builder().dialects(GherkinDialects.builtIn()).build();

    @Test
    void writesTheCanonicalKeywordsOfEveryDialect() {
        String portuguese = """
                # language: pt
                Funcionalidade: Pagamento

                  Contexto:
                    Dado um carrinho

                  Cenário: Aprovado
                    Quando paga

                  Regra: Reembolsos

                    Esquema do Cenário: Reembolso <valor>
                      Então devolve <valor>

                      Exemplos:
                        | valor |
                        | 5     |
                """;
        assertThat(BUILT_IN.write(BUILT_IN.parse(portuguese, null))).isEqualTo(portuguese);

        String spanish = "# language: es\nCaracterística: Pago\n\n  Escenario: Aprobado\n    Dado un carrito\n";
        assertThat(BUILT_IN.write(BUILT_IN.parse(spanish, null))).isEqualTo(spanish);
        assertThat(STANDARD.write(STANDARD.parse("Ability: x\n", null))).isEqualTo("Feature: x\n");
    }

    @Test
    void stillMatchesTheLongestKeywordFirst() {
        Feature feature = BUILT_IN.parse("""
                # language: pt
                Funcionalidade: x
                  Cenário de Fundo:
                    Dado algo
                  Cenário: y
                    Dado outra coisa
                """, null).get(0);
        assertThat(feature.background()).isNotNull();
        assertThat(feature.scenarios()).extracting(Scenario::name).containsExactly("y");
    }

    @Test
    void keepsTheDelimiterOfEachDocString() {
        String text = """
                Feature: Docs

                  Scenario: Fences
                    Given backticks:
                      ```json
                      {"q": "\\"\\"\\" inside", "fence": "\\`\\`\\`"}
                      ```
                    And quotes:
                      \"\"\"
                      ``` inside, \\"\\"\\" escaped
                      \"\"\"
                """;
        Feature feature = STANDARD.parse(text, null).get(0);
        List<StepNode> steps = feature.scenarios().get(0).steps();

        assertThat(steps.get(0).docString().delimiter()).isEqualTo(DocString.BACKTICKS);
        assertThat(steps.get(0).docString().content()).isEqualTo("{\"q\": \"\\\"\\\"\\\" inside\", \"fence\": \"```\"}");
        assertThat(steps.get(1).docString().delimiter()).isEqualTo(DocString.QUOTES);
        assertThat(steps.get(1).docString().content()).isEqualTo("``` inside, \"\"\" escaped");
        assertThat(STANDARD.write(List.of(feature))).isEqualTo(text);

        ExpressionContext ctx = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return "v".equals(name) ? Optional.of("1") : Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
        Feature parsed = STANDARD.parse("""
                Feature: x
                  Scenario Outline: y
                    Given a doc:
                      ```
                      <a> ${v}
                      ```
                    Examples:
                      | a |
                      | 2 |
                """, null).get(0);
        Feature expanded = STANDARD.interpolator().resolve(STANDARD.expand(parsed), ctx);
        DocString resolved = expanded.scenarios().get(0).steps().get(0).docString();
        assertThat(resolved.content()).isEqualTo("2 1");
        assertThat(resolved.delimiter()).isEqualTo(DocString.BACKTICKS);

        assertThat(DocString.of("x").delimiter()).isEqualTo(DocString.QUOTES);
        assertThat(new DocString(null, "x", null).delimiter()).isEqualTo(DocString.QUOTES);
        assertThatThrownBy(() -> new DocString(null, "x", "~~~")).isInstanceOf(IllegalArgumentException.class);
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Wait {
        TimeUnit unit() default TimeUnit.MILLISECONDS;

        String label() default "";
    }

    @Test
    void keepsUnquotedWordsUnquoted() {
        String text = """
                # extended: true
                @Wait(unit = SECONDS, label = "SECONDS")
                @Window(unit = TimeUnit.SECONDS, size = 250ms, mode = "quoted")
                Feature: x
                """;
        Feature feature = STANDARD.parse(text, null).get(0);
        Tag window = feature.tags().get(1);

        assertThat(window.attribute("unit")).contains(new Word("TimeUnit.SECONDS"));
        assertThat(window.attribute("size")).contains(new Word("250ms"));
        assertThat(window.attribute("mode")).contains("quoted");
        assertThat(STANDARD.write(List.of(feature))).isEqualTo(text);

        Wait wait = TagBinder.bind(Wait.class, feature.tags().get(0));
        assertThat(wait.unit()).isEqualTo(TimeUnit.SECONDS);
        assertThat(wait.label()).isEqualTo("SECONDS");
        assertThat(STANDARD.scenarios(List.of(feature.toBuilder()
                .addScenario(Scenario.builder().name("s").build()).build()), "@Window(size = 250ms)")).hasSize(1);
    }

    @Test
    void refusesWordsThatWouldNotReadBackAsWords() {
        for (String text : List.of("", "two words", "a,b", "(x)", "\"q\"", "@tag", "42", "1.5", "true", "null", "#x")) {
            assertThatThrownBy(() -> new Word(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new Word("SECONDS")).hasToString("SECONDS");
        assertThat(TagSyntax.print(Tag.of("T", Map.of("unit", new Word("HOURS"))))).isEqualTo("@T(unit = HOURS)");
    }
}
