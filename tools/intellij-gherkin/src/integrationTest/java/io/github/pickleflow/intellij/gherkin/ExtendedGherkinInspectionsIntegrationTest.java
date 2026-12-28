package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.InspectionProfileEntry;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ex.LocalInspectionToolWrapper;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.intellij.gherkin.inspection.FeatureProblemInspection;
import io.github.pickleflow.intellij.gherkin.inspection.ProbableMistakeInspection;
import io.github.pickleflow.intellij.gherkin.inspection.UndeclaredTagInspection;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.github.pickleflow.intellij.gherkin.settings.TagPolicy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The problems of a feature as inspections: each family one inspection, which the profile turns off and sets the
 * severity of, while syntax errors stay marked whatever the profile says.
 */
public class ExtendedGherkinInspectionsIntegrationTest extends BasePlatformTestCase {

    /** A nameless feature, which is valid Gherkin but probably not meant, and a tag without a name. */
    private static final String FEATURE = """
            Feature:
              Scenario: Pay
                Given a cart
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    public void testEveryProblemButASyntaxErrorIsReportedByExactlyOneInspection() {
        Set<Problem> reported = EnumSet.noneOf(Problem.class);
        for (InspectionProfileEntry entry : FeatureInspections.all()) {
            for (Problem problem : ((FeatureProblemInspection) entry).problems()) {
                assertTrue(problem + " is reported by two inspections", reported.add(problem));
                assertNotSame(problem + " is a syntax error", Problem.Group.SYNTAX, problem.group());
            }
        }
        Set<Problem> expected = EnumSet.noneOf(Problem.class);
        for (Problem problem : Problem.values()) {
            if (problem.group() != Problem.Group.SYNTAX) {
                expected.add(problem);
            }
        }
        assertEquals(expected, reported);
    }

    public void testEveryInspectionIsNamedGroupedAndDescribed() {
        List<LocalInspectionEP> registered = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                .filter(inspection -> "ExtendedGherkin".equals(inspection.language))
                .toList();
        assertEquals(9, registered.size());
        for (LocalInspectionEP inspection : registered) {
            LocalInspectionToolWrapper wrapper = new LocalInspectionToolWrapper(inspection);
            assertTrue(wrapper.getShortName(), wrapper.getShortName().startsWith("ExtendedGherkin"));
            assertFalse(wrapper.getShortName(), wrapper.getDisplayName().isBlank());
            assertEquals("PickleFlow", wrapper.getGroupDisplayName());
            assertNotNull(wrapper.getShortName() + " has a description", wrapper.loadDescription());
        }
    }

    public void testAnOutlineWithoutExamplesGetsATableForTheColumnsItNames() {
        PsiFile file = myFixture.configureByText("pay.feature", """
                Feature: Pay
                  Scenario Outline: Pay <kind>
                    Given a <kind> card
                    When paying <amount>
                """);

        myFixture.launchAction(myFixture.getAllQuickFixes().stream()
                .filter(fix -> fix.getText().equals("Add Examples with kind, amount"))
                .findFirst()
                .orElseThrow());

        assertEquals("""
                Feature: Pay
                  Scenario Outline: Pay <kind>
                    Given a <kind> card
                    When paying <amount>

                    Examples:
                      | kind | amount |
                      |      |        |
                """, file.getText());
        assertTrue(myFixture.doHighlighting().stream().noneMatch(info -> info.getDescription() != null
                && info.getDescription().contains("has no Examples")));
    }

    public void testAnOutlineNamingNoColumnBecomesAScenario() {
        PsiFile file = myFixture.configureByText("pay.feature", """
                Feature: Pay
                  Scenario Outline: Pay
                    Given a card
                """);

        myFixture.launchAction(myFixture.getAllQuickFixes().stream()
                .filter(fix -> fix.getText().equals("Change to 'Scenario'"))
                .findFirst()
                .orElseThrow());

        assertEquals("""
                Feature: Pay
                  Scenario: Pay
                    Given a card
                """, file.getText());
    }

    public void testARowShorterThanItsTableIsFilledWithEmptyCells() {
        PsiFile file = myFixture.configureByText("prices.feature", """
                Feature: Prices
                  Scenario: List
                    Given the prices
                      | item | price |
                      | book |
                """);

        myFixture.launchAction(myFixture.getAllQuickFixes().stream()
                .filter(fix -> fix.getText().equals("Add 1 empty cell"))
                .findFirst()
                .orElseThrow());

        assertTrue(file.getText(), file.getText().contains("      | book |       |\n"));
        assertTrue(myFixture.doHighlighting(HighlightSeverity.ERROR).isEmpty());
    }

    public void testAProblemTakesTheSeverityTheInspectionProfileGivesIt() {
        PsiFile file = myFixture.configureByText("nameless.feature", FEATURE);

        ProblemDescriptor[] descriptors = new ProbableMistakeInspection()
                .checkFile(file, InspectionManager.getInstance(getProject()), true);

        assertNotNull(descriptors);
        assertEquals(1, descriptors.length);
        assertEquals("the profile's level, warning by default", ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
                descriptors[0].getHighlightType());
        assertEquals(List.of(HighlightSeverity.WARNING), severitiesOf("no name"));
    }

    public void testAProblemWhoseSeverityTheFeaturesSettingsDecideKeepsIt() {
        PsiFile file = myFixture.configureByText("strict.feature", """
                # extended: true
                @undeclared
                Feature: Strict
                """);
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(getProject());
        try {
            settings.update(new TagPolicy(TagPolicy.Strictness.WARNING, false), false, "");

            ProblemDescriptor[] descriptors = new UndeclaredTagInspection()
                    .checkFile(file, InspectionManager.getInstance(getProject()), true);

            assertNotNull(descriptors);
            assertEquals(1, descriptors.length);
            assertEquals("a warning, as strict tags say, even at the inspection's error level",
                    ProblemHighlightType.WARNING, descriptors[0].getHighlightType());
        } finally {
            settings.update(new TagPolicy(TagPolicy.Strictness.OFF, false), false,
                    ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        }
    }

    public void testATurnedOffInspectionShowsNothingButSyntaxErrorsStay() {
        myFixture.configureByText("broken.feature", """
                Feature:
                  Given a step outside a scenario
                  Scenario: Pay
                    Given a cart
                """);
        assertFalse(severitiesOf("no name").isEmpty());
        List<HighlightSeverity> syntax = severitiesOf("Did not expect the step");
        assertEquals(List.of(HighlightSeverity.ERROR), syntax);

        myFixture.disableInspections(new ProbableMistakeInspection());

        assertEquals(List.of(), severitiesOf("no name"));
        assertEquals("syntax errors are no inspection's", syntax, severitiesOf("Did not expect the step"));
    }

    public void testInspectCodeReportsTheProblemsToo() {
        PsiFile file = myFixture.configureByText("nameless.feature", FEATURE);

        ProblemDescriptor[] descriptors = new ProbableMistakeInspection()
                .checkFile(file, InspectionManager.getInstance(getProject()), false);

        assertNotNull(descriptors);
        List<String> found = Arrays.stream(descriptors).map(ProblemDescriptor::getDescriptionTemplate).toList();
        assertTrue(found.toString(), found.stream().anyMatch(message -> message.contains("no name")));
    }

    /** The severity of each problem shown whose message mentions {@code text}. */
    private List<HighlightSeverity> severitiesOf(String text) {
        List<HighlightSeverity> severities = new ArrayList<>();
        for (HighlightInfo info : myFixture.doHighlighting()) {
            if (info.getSeverity().compareTo(HighlightSeverity.WEAK_WARNING) >= 0 && info.getDescription() != null
                    && info.getDescription().contains(text)) {
                severities.add(info.getSeverity());
            }
        }
        return severities;
    }
}
