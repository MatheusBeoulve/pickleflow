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

class StepAnalysisWhereTest {

    private static final TagType ENV = new TagType(
            "com.acme.Env",
            "Env",
            List.of(),
            "Target environment",
            List.of(MetaTarget.values()),
            false,
            "",
            List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null))
    );

    @Test
    void narrowsStepsByWhereFilterPerScenarioExamplesAndBackground() {
        GherkinLanguage language = GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .tagType(ENV)
                        .stepType(StepType.of("EnvSteps#verifyProd", StepType.Kind.WHEN,
                                "the deployment verification runs").withWhere("@Env(\"prod\")"))
                        .stepType(StepType.of("EnvSteps#verifyDev", StepType.Kind.WHEN,
                                "the deployment verification runs").withWhere("@Env(\"dev\")"))
                        .build())
                .build();

        String validText = """
                # extended: true
                Feature: Environment Narrowing

                  Background:
                    When the deployment verification runs

                  @Env("prod")
                  Scenario: Production check
                    When the deployment verification runs

                  @Env("dev")
                  Scenario: Development check
                    When the deployment verification runs
                """;

        SyntaxTree validTree = language.parse(validText);
        assertThat(language.diagnostics(validTree)).isEmpty();
        assertThat(language.matchedStepAt(validTree, validText.indexOf("When the deployment verification runs",
                validText.indexOf("Production check")))
                .map(match -> match.stepType().id()))
                .contains("EnvSteps#verifyProd");
        assertThat(language.matchedStepAt(validTree, validText.indexOf("When the deployment verification runs",
                validText.indexOf("Development check")))
                .map(match -> match.stepType().id()))
                .contains("EnvSteps#verifyDev");

        String missingText = """
                # extended: true
                Feature: Missing Environment

                  @Env("qa")
                  Scenario: QA check
                    When the deployment verification runs
                """;
        SyntaxTree missingTree = language.parse(missingText);
        List<Diagnostic> missing = language.diagnostics(missingTree);
        assertThat(missing).extracting(Diagnostic::problem).containsExactly(Problem.STEP_FILTERED_OUT);
        assertThat(missing.get(0).list("definitions")).containsExactlyInAnyOrder("EnvSteps#verifyDev", "EnvSteps#verifyProd");
        assertThat(missing.get(0).list("filters")).hasSize(2).allMatch(filter -> !filter.isEmpty());
    }
}
