package io.pickleflow.gherkin;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.writer.GherkinWriter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link DefaultGherkin#builder()} takes every part from the caller and discovers nothing. */
class PortableBuilderTest {

    private static final String TEXT = """
            Feature: Checkout

              @smoke
              Scenario Outline: Pays ${kind:card} <n>
                Given a cart

                Examples:
                  | n |
                  | 1 |
            """;

    private static ExpressionContext context(Map<String, Object> vars, Map<String, Object> beans,
                                             boolean restricted) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.ofNullable(beans.get(name));
            }

            @Override
            public boolean restricted() {
                return restricted;
            }
        };
    }

    @Test
    void readsWritesQueriesAndResolvesWithTheGivenParts() {
        Gherkin gherkin = DefaultGherkin.builder().build();

        Feature feature = gherkin.parse(TEXT, null).get(0);
        assertThat(gherkin.dialects()).isEqualTo(GherkinDialects.standard());
        assertThat(gherkin.write(List.of(feature))).isEqualTo(TEXT);
        assertThat(gherkin.scenarios(List.of(feature), "@smoke")).hasSize(1);
        Feature resolved = gherkin.interpolator().resolve(gherkin.expand(feature), context(Map.of(), Map.of(), false));
        assertThat(resolved.scenarios().get(0).name()).isEqualTo("Pays card 1");
        assertThat(gherkin.docStringLanguages()).isEqualTo(DocStringLanguages.none());
    }

    @Test
    void toBuilderStartsFromTheInstancesParts() {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .dialects(GherkinDialects.builtIn())
                .build();
        DefaultGherkin gherkin = DefaultGherkin.builder()
                .vocabulary(vocabulary)
                .build();

        Gherkin derived = gherkin.toBuilder().build();

        assertThat(gherkin.vocabulary()).isEqualTo(vocabulary);
        assertThat(derived.vocabulary()).isEqualTo(vocabulary);
        assertThat(derived.dialects()).isEqualTo(GherkinDialects.builtIn());
        assertThat(derived.parse(TEXT, null)).isEqualTo(gherkin.parse(TEXT, null));
        Feature resolved = derived.interpolator().resolve(
                derived.expand(derived.parse(TEXT, null).get(0)),
                context(Map.of("kind", "cash"), Map.of(), false));
        assertThat(resolved.scenarios().get(0).name()).isEqualTo("Pays cash 1");
        assertThat(derived.docStringLanguages()).isEqualTo(DocStringLanguages.none());
    }

    @Test
    void appliesVocabularyDialectsAndValueSyntax() {
        ValueSyntax mustache = ValueSyntax.builder()
                .placeholder("{{", "}}")
                .placeholderDefault("|")
                .build();
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .dialects(GherkinDialects.builtIn())
                .valueSyntax(mustache)
                .build();
        Gherkin gherkin = DefaultGherkin.builder()
                .vocabulary(vocabulary)
                .build();

        String portuguese = """
                # language: pt
                Funcionalidade: Pagamento
                  Cenário: Paga {{kind|cartão}}
                    Dado um carrinho
                """;
        Feature parsed = gherkin.parse(portuguese, null).get(0);

        assertThat(gherkin.dialects()).isEqualTo(GherkinDialects.builtIn());
        assertThat(parsed.language()).isEqualTo("pt");
        Feature resolved = gherkin.interpolator().resolve(parsed, context(Map.of(), Map.of(), false));
        assertThat(resolved.scenarios().get(0).name()).isEqualTo("Paga cartão");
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

    @Test
    void forwardsBeansAndRestrictedToPluggedExpressionEngineThroughToBuilder() {
        AtomicBoolean seenRestricted = new AtomicBoolean();
        AtomicReference<Optional<Object>> seenBean = new AtomicReference<>(Optional.empty());
        ExpressionEngine capturingEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext ctx, Class<T> clazz) {
                seenRestricted.set(ctx.restricted());
                seenBean.set(ctx.bean("idGenerator"));
                return ctx.bean("idGenerator").map(Object::toString).map(clazz::cast);
            }
        };
        DefaultGherkin gherkin = DefaultGherkin.builder()
                .expressions(capturingEngine)
                .build();

        Gherkin derived = gherkin.toBuilder().build();
        Feature resolved = derived.interpolator().resolve(
                derived.parse("Feature: F\n  Scenario: S\n    Given key \"#{id}\"\n", null).get(0),
                context(Map.of(), Map.of("idGenerator", "GEN-42"), true));

        assertThat(seenRestricted.get()).isTrue();
        assertThat(seenBean.get()).contains("GEN-42");
        assertThat(resolved.scenarios().get(0).steps().get(0).text()).isEqualTo("key \"GEN-42\"");
    }
}
