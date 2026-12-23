package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayRenderer;
import com.intellij.codeInsight.hints.declarative.impl.InlayPresentationEntry;
import com.intellij.codeInsight.hints.declarative.impl.TextInlayPresentationEntry;
import com.intellij.openapi.editor.Inlay;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext;
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext;
import com.intellij.testFramework.utils.parameterInfo.MockUpdateParameterInfoContext;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinParameterInfoHandler;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinInlayHintsProvider;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinSyntaxHighlighter;
import io.github.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinConfigurable;
import io.github.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinEditorSettings;

import java.util.List;

/**
 * How the arguments of a step matched by Java glue look in the editor: highlighted, with the glue parameter's name
 * before each, either turned off from the Extended Gherkin settings page, and listed by Parameter Info.
 */
public class PickleFlowStepArgumentDisplayIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final String FEATURE = """
            @smoke
            Feature: Cart
              Scenario: Add
                Given I add AAA-1111 to the cart
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                    public String sku(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void add(String item) {}
                    @When("I move {int} of {sku} to {string}")
                    public void move(int count, String item, String list) {}
                    @Then("the cart is empty")
                    public void empty() {}
                }
                """);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            ExtendedGherkinInlayHintsProvider.show(true);
            ExtendedGherkinEditorSettings.getInstance().highlightStepArguments(true);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testAMatchedStepsArgumentIsHighlightedAndNamedByDefault() {
        myFixture.configureByText("cart.feature", FEATURE);

        assertEquals(List.of("AAA-1111"), highlightedArguments());
        assertEquals(List.of("item: before AAA-1111"), inlays());
    }

    public void testTheHighlightCanBeTurnedOffAndOnAgain() {
        myFixture.configureByText("cart.feature", FEATURE);

        ExtendedGherkinEditorSettings.getInstance().highlightStepArguments(false);
        assertEquals(List.of(), highlightedArguments());
        assertEquals("the names stay", List.of("item: before AAA-1111"), inlays());

        ExtendedGherkinEditorSettings.getInstance().highlightStepArguments(true);
        assertEquals(List.of("AAA-1111"), highlightedArguments());
    }

    public void testTheParameterNamesCanBeTurnedOffAndOnAgain() {
        myFixture.configureByText("cart.feature", FEATURE);
        assertEquals(List.of("item: before AAA-1111"), inlays());

        ExtendedGherkinInlayHintsProvider.show(false);
        assertEquals(List.of(), inlays());
        assertEquals("the highlight stays", List.of("AAA-1111"), highlightedArguments());

        ExtendedGherkinInlayHintsProvider.show(true);
        assertEquals(List.of("item: before AAA-1111"), inlays());
    }

    public void testTheSettingsPageTurnsBothOffAndOn() {
        myFixture.configureByText("cart.feature", FEATURE);
        ExtendedGherkinConfigurable page = new ExtendedGherkinConfigurable(getProject());
        try {
            page.createComponent();
            assertTrue(page.showParameterNames().isSelected());
            assertTrue(page.highlightArguments().isSelected());

            page.showParameterNames().setSelected(false);
            page.highlightArguments().setSelected(false);
            page.apply();
            assertEquals(List.of(), highlightedArguments());
            assertEquals(List.of(), inlays());

            page.showParameterNames().setSelected(true);
            page.highlightArguments().setSelected(true);
            page.apply();
            assertEquals(List.of("AAA-1111"), highlightedArguments());
            assertEquals(List.of("item: before AAA-1111"), inlays());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testParameterInfoListsTheArgumentsAndHighlightsTheOneAtTheCaret() {
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Move
                    When I move 2 of AAA-1111 to "<caret>saved"
                """);

        assertEquals("count: int, item: String, list: String", parameterInfo());
        assertEquals("list: String", highlighted());

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("AAA-1111"));
        assertEquals("item: String", highlighted());

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("move"));
        assertEquals("", highlighted());
    }

    public void testParameterInfoTellsOfAStepWithoutArgumentsAndNothingOfAnUnmatchedOne() {
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Empty
                    Then the cart <caret>is empty
                    And nothing matches this
                """);
        assertEquals("<no parameters>", parameterInfo());

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("nothing"));
        ExtendedGherkinParameterInfoHandler handler = new ExtendedGherkinParameterInfoHandler();
        assertNull(handler.findElementForParameterInfo(
                new MockCreateParameterInfoContext(myFixture.getEditor(), myFixture.getFile())));
    }

    /** Parameter Info's text at the caret, as it would show. */
    private String parameterInfo() {
        return parameterInfoUi().getText();
    }

    /** Parameter Info at the caret, as it would show. */
    private MockParameterInfoUIContext<?> parameterInfoUi() {
        ExtendedGherkinParameterInfoHandler handler = new ExtendedGherkinParameterInfoHandler();
        MockCreateParameterInfoContext create =
                new MockCreateParameterInfoContext(myFixture.getEditor(), myFixture.getFile());
        var step = handler.findElementForParameterInfo(create);
        assertNotNull("No Parameter Info at the caret", step);
        MockUpdateParameterInfoContext update =
                new MockUpdateParameterInfoContext(myFixture.getEditor(), myFixture.getFile(), create.getItemsToShow());
        update.setParameterOwner(step);
        handler.updateParameterInfo(step, update);
        MockParameterInfoUIContext<?> ui = new MockParameterInfoUIContext<>(step);
        ui.setCurrentParameterIndex(update.getCurrentParameter());
        Object[] items = create.getItemsToShow();
        assertNotNull("Parameter Info shows items", items);
        handler.updateUI((StepMatcher.Match) items[0], ui);
        return ui;
    }

    /** The highlighted part of Parameter Info's text at the caret. */
    private String highlighted() {
        MockParameterInfoUIContext<?> ui = parameterInfoUi();
        return ui.getHighlightStart() < 0 ? "" : ui.getText().substring(ui.getHighlightStart(), ui.getHighlightEnd());
    }

    /** The text of each run highlighted as a step argument. */
    private List<String> highlightedArguments() {
        String text = myFixture.getEditor().getDocument().getText();
        return myFixture.doHighlighting().stream()
                .filter(info -> ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT.equals(info.forcedTextAttributesKey))
                .map(info -> text.substring(info.getStartOffset(), info.getEndOffset()))
                .toList();
    }

    /** Each inline hint, as its label and the text it stands before. */
    private List<String> inlays() {
        myFixture.doHighlighting();
        String text = myFixture.getEditor().getDocument().getText();
        return myFixture.getEditor().getInlayModel().getInlineElementsInRange(0, text.length()).stream()
                .map(inlay -> describe(inlay, text))
                .toList();
    }

    private static String describe(Inlay<?> inlay, String text) {
        String label = label(inlay);
        if (!label.endsWith(":")) {
            return label;
        }
        int end = text.indexOf(' ', inlay.getOffset());
        return label + " before " + text.substring(inlay.getOffset(), end < 0 ? text.length() : end);
    }

    /** The hint's text, as the declarative inlay hints render it. */
    @SuppressWarnings("UnstableApiUsage") // test-only probe of IDE internals
    private static String label(Inlay<?> inlay) {
        if (!(inlay.getRenderer() instanceof DeclarativeInlayRenderer renderer)) {
            return inlay.getRenderer().toString();
        }
        StringBuilder label = new StringBuilder();
        for (InlayPresentationEntry entry : renderer.getPresentationList().getEntries()) {
            if (entry instanceof TextInlayPresentationEntry textEntry) {
                label.append(textEntry.getText());
            }
        }
        return label.toString();
    }
}
