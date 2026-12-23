package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** A scenario is explained as it runs: its Background's steps resolved for it alone. */
class ScenarioExplanationTest {

    private static final TagType ENV = new TagType("com.acme.Env", "Env", List.of(), "Target environment",
            List.of(MetaTarget.values()), false, "",
            List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder()
            .vocabulary(GherkinVocabulary.builder()
                    .tagType(ENV)
                    .stepType(StepType.of("EnvSteps#verifyProd", StepType.Kind.WHEN,
                            "the deployment verification runs").withWhere("@Env(\"prod\")"))
                    .stepType(StepType.of("EnvSteps#verifyDev", StepType.Kind.WHEN,
                            "the deployment verification runs").withWhere("@Env(\"dev\")"))
                    .stepType(StepType.of("CartSteps#add", StepType.Kind.GIVEN, "{int} items in the cart"))
                    .build())
            .build();

    private static final String TEXT = """
            # extended: true
            @Shop
            Feature: Deployments

              Background:
                When the deployment verification runs

              Rule: Checks
                @Env("prod")
                Scenario: Production check
                  Given 2 items in the cart

                @Env("qa")
                Scenario Outline: QA check <n>
                  Given <n> items in the cart
                  And nothing else

                  @Fast
                  Examples: small
                    | n |
                    | 1 |
                    | 3 |
            """;

    @Test
    void aBackgroundStepRunsWithTheDefinitionLeftForThisScenario() {
        SyntaxTree tree = LANGUAGE.parse(TEXT);
        ScenarioExplanation production = LANGUAGE.explainScenario(tree, TEXT.indexOf("Given 2")).orElseThrow();

        assertThat(production.feature()).isEqualTo("Deployments");
        assertThat(production.rule()).isEqualTo("Checks");
        assertThat(production.name()).isEqualTo("Production check");
        assertThat(production.outline()).isFalse();
        assertThat(production.tags()).extracting(ScenarioExplanation.Tag::text, ScenarioExplanation.Tag::origin)
                .containsExactly(tuple("@Shop", ScenarioExplanation.Origin.FEATURE),
                        tuple("@Env(\"prod\")", ScenarioExplanation.Origin.SCENARIO));
        assertThat(production.steps()).extracting(ScenarioExplanation.Step::origin)
                .containsExactly(ScenarioExplanation.Origin.FEATURE, ScenarioExplanation.Origin.SCENARIO);
        assertThat(production.steps().getFirst().match()).isNotNull();
        assertThat(production.steps().getFirst().match().stepType().id()).isEqualTo("EnvSteps#verifyProd");
        assertThat(production.steps().get(1).match().arguments()).hasSize(1);
        assertThat(production.diagnostics()).isEmpty();
    }

    @Test
    void aStepNarrowedAwayFromThisScenarioIsItsProblemHere() {
        SyntaxTree tree = LANGUAGE.parse(TEXT);
        ScenarioExplanation qa = LANGUAGE.explainScenario(tree, TEXT.indexOf("@Env(\"qa\")")).orElseThrow();

        assertThat(qa.name()).isEqualTo("QA check <n>");
        assertThat(qa.outline()).isTrue();
        ScenarioExplanation.Step background = qa.steps().getFirst();
        assertThat(background.match()).isNull();
        assertThat(background.diagnostics()).extracting(Diagnostic::problem)
                .containsExactly(Problem.STEP_FILTERED_OUT);
        assertThat(qa.steps().get(2).diagnostics()).extracting(Diagnostic::problem)
                .containsExactly(Problem.STEP_UNIMPLEMENTED);
        assertThat(qa.diagnostics()).extracting(Diagnostic::problem)
                .containsExactly(Problem.STEP_FILTERED_OUT, Problem.STEP_UNIMPLEMENTED);
        ScenarioExplanation.Examples small = qa.examples().getFirst();
        assertThat(small.tags()).extracting(ScenarioExplanation.Tag::text).containsExactly("@Fast");
        assertThat(small.columns()).containsExactly("n");
        assertThat(small.rows()).extracting(ScenarioExplanation.Row::values)
                .containsExactly(List.of("1"), List.of("3"));

        // the editor's view of the Background step, for every scenario at once, finds it fine for one of them
        assertThat(LANGUAGE.diagnostics(tree)).extracting(Diagnostic::problem)
                .doesNotContain(Problem.STEP_FILTERED_OUT);
    }

    @Test
    void outsideAScenarioThereIsNothingToExplain() {
        SyntaxTree tree = LANGUAGE.parse(TEXT);
        assertThat(LANGUAGE.explainScenario(tree, TEXT.indexOf("Background"))).isEmpty();
        assertThat(LANGUAGE.explainScenario(tree, TEXT.length() + 1)).isEmpty();
    }
}
