package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableStep;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Glue a host-language plugin says exists but the feature cannot use, as the Gherkin plugin shows it, knowing nothing
 * of why: the host's reason and fixes on the steps and DocString content types it matches, and on a second completion.
 */
public class ExtendedGherkinUnavailableGlueIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    private static final StepType ORDER = step("orders#order", "an order");
    private static final ParameterTypeSchema THING = new ParameterTypeSchema("{thing}", List.of("THING-\\d+"), 0, "",
            "Thing", "");

    private final RecordingFix reach = new RecordingFix("Make it reach");

    public void testStepsMatchingUnavailableGlueSayWhyAndOfferTheHostsFixes() {
        register(List.of(ORDER));
        PsiFile file = myFixture.configureByText("orders.feature", """
                Feature: Orders
                  Scenario: Place
                    Given an order
                    And a hidden step
                    And a broken step THING-7
                    And no such step
                    And an order
                      \"""receipt
                      total
                      \"""
                """);
        List<HighlightInfo> highlights = myFixture.doHighlighting();

        HighlightInfo hidden = on(file, highlights, "a hidden step");
        assertEquals(HighlightSeverity.WARNING, hidden.getSeverity());
        assertEquals("A step definition matches, but does not reach this feature: Far.away is somewhere else",
                hidden.getDescription());

        // a definition's own parameter types read the step, though the feature's language has none of them
        HighlightInfo broken = on(file, highlights, "a broken step THING-7");
        assertEquals(HighlightSeverity.ERROR, broken.getSeverity());
        assertEquals("The step definition matching this step cannot be used: Broken.thing needs a converter",
                broken.getDescription());

        HighlightInfo none = on(file, highlights, "no such step");
        assertEquals("No step definition matches 'no such step'", none.getDescription());

        HighlightInfo receipt = on(file, highlights, "receipt");
        assertEquals(HighlightSeverity.WARNING, receipt.getSeverity());
        assertEquals("DocString content type 'receipt' is converted only by glue that does not reach this feature: "
                + "Receipts.read is somewhere else", receipt.getDescription());

        myFixture.getEditor().getCaretModel().moveToOffset(hidden.getStartOffset());
        IntentionAction fix = myFixture.getAvailableIntention("Make it reach");
        assertNotNull("the host's fix is offered on the step", fix);
        myFixture.launchAction(fix);
        assertEquals(1, reach.invocations);
    }

    public void testWithNoUsableStepDefinitionStepsMatchingUnavailableGlueAreStillReported() {
        register(List.of());
        PsiFile file = myFixture.configureByText("orders.feature", """
                Feature: Orders
                  Scenario: Place
                    Given a hidden step
                    And no such step
                """);
        List<HighlightInfo> highlights = myFixture.doHighlighting();
        HighlightInfo hidden = on(file, highlights, "a hidden step");
        assertEquals("A step definition matches, but does not reach this feature: Far.away is somewhere else",
                hidden.getDescription());
        // with no step definition to use, the language checks no step: a step matching nothing is not reported
        assertTrue(highlights.stream().noneMatch(info -> info.getDescription() != null
                && info.getDescription().contains("no such step")));
    }

    public void testUnavailableGlueIsCompletedOnlyOnASecondCompletion() {
        // two usable steps, so the first completion opens a lookup rather than inserting its only item
        register(List.of(ORDER, step("orders#apple", "an apple")));
        myFixture.configureByText("orders.feature", """
                Feature: Orders
                  Scenario: Place
                    Given a<caret>
                """);
        LookupElement[] first = myFixture.complete(CompletionType.BASIC, 1);
        List<String> firstStrings = first == null ? List.of() : lookupStrings(first);
        assertFalse("first completion: " + firstStrings, firstStrings.contains("a hidden step"));

        LookupElement[] second = myFixture.complete(CompletionType.BASIC, 2);
        assertNotNull(second);
        List<String> secondStrings = lookupStrings(second);
        assertTrue("second completion: " + secondStrings, secondStrings.contains("a hidden step"));
        assertTrue("second completion: " + secondStrings, secondStrings.contains("an order"));
        assertTrue("usable glue first: " + secondStrings,
                secondStrings.indexOf("an order") < secondStrings.indexOf("a hidden step"));
    }

    // ---------------------------------------------------------------------------------------------------------------

    private void register(List<StepType> available) {
        GherkinGlueUnavailability elsewhere = new GherkinGlueUnavailability(
                GherkinGlueUnavailability.Kind.OUT_OF_REACH, "Far.away is somewhere else", List.of(reach));
        List<ParameterTypeSchema> withThing = new ArrayList<>(ParameterTypeSchema.defaults());
        withThing.add(THING);
        GherkinGlueSnapshot glue = GherkinGlueSnapshot.builder(GherkinVocabulary.builder().stepTypes(available).build())
                .unavailableSteps(List.of(
                        new GherkinUnavailableStep(step("far#away", "a hidden step"), ParameterTypeSchema.defaults(),
                                elsewhere),
                        new GherkinUnavailableStep(step("broken#thing", "a broken step {thing}"), withThing,
                                new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.BROKEN,
                                        "Broken.thing needs a converter", List.of()))))
                .unavailableDocStringTypes(List.of(new GherkinUnavailableDocStringType("receipt",
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                "Receipts.read is somewhere else", List.of()))))
                .build();
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new GherkinGlueContributor() {
            @Override
            public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
                return glue;
            }

            @Override
            public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
                return ModificationTracker.NEVER_CHANGED;
            }
        }), getTestRootDisposable());
    }

    private static StepType step(String id, String pattern) {
        return new StepType(id, StepType.Kind.ANY, pattern, StepType.PatternKind.EXPRESSION, List.of(),
                StepType.Argument.ANY, "", "");
    }

    /** The warning or error covering exactly {@code text}, the first place it is in the file. */
    private static HighlightInfo on(PsiFile file, List<HighlightInfo> highlights, String text) {
        int offset = file.getText().indexOf(text);
        return highlights.stream()
                .filter(info -> info.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0)
                .filter(info -> info.getStartOffset() == offset && info.getEndOffset() == offset + text.length())
                .findFirst()
                .orElseThrow(() -> new AssertionError("no highlight on '" + text + "' in " + highlights));
    }

    private static List<String> lookupStrings(LookupElement[] elements) {
        return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
    }

    /** A host fix that records being run. */
    private static final class RecordingFix implements IntentionAction {

        private final String text;
        int invocations;

        RecordingFix(String text) {
            this.text = text;
        }

        @Override
        public @NotNull String getText() {
            return text;
        }

        @Override
        public @NotNull String getFamilyName() {
            return text;
        }

        @Override
        public boolean isAvailable(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            return true;
        }

        @Override
        public void invoke(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            invocations++;
        }

        @Override
        public boolean startInWriteAction() {
            return false;
        }
    }
}
