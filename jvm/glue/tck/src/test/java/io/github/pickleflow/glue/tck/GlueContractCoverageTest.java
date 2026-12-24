package io.github.pickleflow.glue.tck;

import io.github.pickleflow.compat.cucumber.glue.CucumberGlueDialect;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** The contract is complete: every case expects every file, and the cases show every problem glue can have. */
class GlueContractCoverageTest {

    private static final Pattern CODE = Pattern.compile("\"code\": \"([^\"]+)\"");

    /**
     * The problems no case shows, and why: each is found outside the shared glue rules, or cannot be written in code
     * that compiles.
     */
    private static final Map<JvmProblem, String> NOT_FROM_GLUE = Map.ofEntries(
            Map.entry(JvmProblem.POLICY_BY_CLASS_MISSING, "only unresolved code names no class"),
            Map.entry(JvmProblem.CONFIGURED_BY_CLASS_MISSING, "only unresolved code names no class"),
            Map.entry(JvmProblem.STEP_DEFINITION_INVALID, "the rules check the pattern before the step is made"),
            Map.entry(JvmProblem.OBSERVER_EVENT_UNAVAILABLE, "found when bytecode is written"),
            Map.entry(JvmProblem.GLUE_SOURCE_ERROR, "the dialects' own codes stand for it"),
            Map.entry(JvmProblem.GLUE_SOURCE_WARNING, "the dialects' own codes stand for it"),
            Map.entry(JvmProblem.GLUE_GENERATED_LATE, "found by a build"),
            Map.entry(JvmProblem.TAG_GENERATED_LATE, "found by a build"),
            Map.entry(JvmProblem.LIBRARY_INDEX_UNREADABLE, "found reading the class path"),
            Map.entry(JvmProblem.CLASSPATH_ENTRY_UNREADABLE, "found reading the class path"),
            Map.entry(JvmProblem.FEATURES_NOT_FOUND, "found looking for features"),
            Map.entry(JvmProblem.FEATURE_UNREADABLE, "found reading features"),
            Map.entry(JvmProblem.DIALECT_UNREADABLE, "found reading Gherkin dialects"),
            Map.entry(JvmProblem.TAG_CONSTRAINT_INVALID, "found checking features"),
            Map.entry(JvmProblem.TAG_POLICY_FAILED, "found running"),
            Map.entry(JvmProblem.TAG_CONFIGURER_FAILED, "found running"),
            Map.entry(JvmProblem.CONFIGURER_FAILED, "found running"),
            Map.entry(JvmProblem.DOCSTRING_TYPE_UNCONVERTED, "found checking features"),
            Map.entry(JvmProblem.OUTPUT_UNWRITABLE, "found writing output"),
            Map.entry(JvmProblem.SPECIFICATION_TOO_LARGE, "found writing bytecode"),
            Map.entry(JvmProblem.INTERNAL_FAILURE, "a fault of PickleFlow's own"));

    @Test
    void everyCaseExpectsEveryFile() {
        assertThat(GlueContract.cases()).isNotEmpty();
        for (GlueCase glueCase : GlueContract.cases()) {
            for (String file : GlueContract.FILES) {
                assertThat(GlueContract.expected(glueCase, file))
                        .as("%s/%s", glueCase.name(), file)
                        .isNotNull();
            }
        }
    }

    @Test
    void theCasesShowEveryProblemOfGlue() {
        Set<String> shown = new TreeSet<>();
        for (GlueCase glueCase : GlueContract.cases()) {
            Matcher codes = CODE.matcher(Objects.requireNonNullElse(
                    GlueContract.expected(glueCase, "diagnostics.json"), ""));
            while (codes.find()) {
                shown.add(codes.group(1));
            }
        }
        Set<String> wanted = new TreeSet<>();
        for (JvmProblem problem : JvmProblem.values()) {
            if (!NOT_FROM_GLUE.containsKey(problem)) {
                wanted.add(problem.code());
            }
        }
        CodeCatalog cucumber = new CucumberGlueDialect().problemCodes();
        for (CodeCatalog.Code code : Objects.requireNonNull(cucumber).codes()) {
            wanted.add(cucumber.owner() + "/" + code.name());
        }
        assertThat(shown).containsAll(wanted);
    }
}
