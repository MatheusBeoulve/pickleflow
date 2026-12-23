package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.refactoring.rename.NameSuggestionProvider;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * Each intention does what its description in Settings | Editor | Intentions shows: applied at the {@code <spot>} of
 * its before template, it gives its after template.
 */
public class ExtendedGherkinIntentionsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void tearDown() throws Exception {
        try {
            TestDialogManager.setTestInputDialog(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testFormatTable() throws IOException {
        assertDoesWhatItsDescriptionShows(new FormatTableIntention());
    }

    public void testInsertTableRow() throws IOException {
        assertDoesWhatItsDescriptionShows(new InsertTableRowIntention());
    }

    public void testConvertToScenarioOutline() throws IOException {
        assertDoesWhatItsDescriptionShows(new ConvertToScenarioOutlineIntention());
    }

    public void testMergeIntoOutline() throws IOException {
        assertDoesWhatItsDescriptionShows(new MergeIntoOutlineIntention());
    }

    public void testMoveToBackground() throws IOException {
        assertDoesWhatItsDescriptionShows(new MoveToBackgroundIntention());
    }

    public void testInlineBackground() throws IOException {
        assertDoesWhatItsDescriptionShows(new InlineBackgroundIntention());
    }

    public void testTheScenarioRefactoringsAreNotOfferedWhereTheyDoNotApply() {
        myFixture.configureByText("intention.feature", """
                Feature: Cart
                  Scenario: <caret>Add
                    Given a user
                    When they add a book
                  Scenario: Remove
                    Given a shop
                    When they remove a book
                """);
        assertFalse(new MoveToBackgroundIntention().isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        assertFalse(new InlineBackgroundIntention().isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        assertFalse(new MergeIntoOutlineIntention().isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
    }

    public void testRenameOutlineColumnStartsTheRenameRefactoring() throws IOException {
        // in tests the refactoring takes the first name suggested, sorted, in place of asking: 'article', for 'product'
        ExtensionTestUtil.maskExtensions(NameSuggestionProvider.EP_NAME,
                List.of((element, context, names) -> {
                    names.add("article");
                    return null;
                }), getTestRootDisposable());
        String directory = "intentionDescriptions/RenameOutlineColumnIntention/";
        String before = template(directory + "before.feature.template");
        String after = template(directory + "after.feature.template");
        int spot = before.indexOf("<spot>");
        myFixture.configureByText("intention.feature", before.replace("<spot>", "").replace("</spot>", ""));
        myFixture.getEditor().getCaretModel().moveToOffset(spot + 1);
        RenameOutlineColumnIntention intention = new RenameOutlineColumnIntention();
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));

        intention.invoke(getProject(), myFixture.getEditor(), myFixture.getFile());

        assertEquals("the header and every <column> follow the refactoring's name", after.replace("product", "article"),
                myFixture.getEditor().getDocument().getText());
    }

    public void testRenameOutlineColumnHasNoPreviewAsItAsksForTheName() {
        myFixture.configureByText("intention.feature", """
                Feature: Cart
                  Scenario Outline: Pay
                    Given <item>

                    Examples:
                      | item |
                      | book |
                """);

        assertSame(IntentionPreviewInfo.EMPTY, new RenameOutlineColumnIntention()
                .generatePreview(getProject(), myFixture.getEditor(), myFixture.getFile()));
    }

    @SuppressWarnings("DialogTitleCapitalization") // intention text uses sentence case, matching IDE command invocation
    private void assertDoesWhatItsDescriptionShows(IntentionAction intention) throws IOException {
        String directory = "intentionDescriptions/" + intention.getClass().getSimpleName() + "/";
        assertNotNull(resource(directory + "description.html"));
        String before = template(directory + "before.feature.template");
        String after = template(directory + "after.feature.template");
        int spot = before.indexOf("<spot>");
        String text = before.replace("<spot>", "").replace("</spot>", "");

        myFixture.configureByText("intention.feature", text);
        myFixture.getEditor().getCaretModel().moveToOffset(spot);
        assertTrue(intention.getText() + " is available at the spot",
                intention.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        // as the IDE invokes it, in a command: the test fixture's own launching guards the document for its preview
        CommandProcessor.getInstance().executeCommand(getProject(), () -> {
            if (intention.startInWriteAction()) {
                WriteAction.run(() -> intention.invoke(getProject(), myFixture.getEditor(), myFixture.getFile()));
            } else {
                intention.invoke(getProject(), myFixture.getEditor(), myFixture.getFile());
            }
        }, intention.getText(), null);

        assertEquals(after, myFixture.getEditor().getDocument().getText());
    }

    /** A template's text, as the IDE shows it: unescaped. */
    private static String template(String path) throws IOException {
        try (InputStream in = Objects.requireNonNull(resource(path), path)) {
            return StringUtil.unescapeXmlEntities(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static InputStream resource(String path) {
        return Objects.requireNonNull(ExtendedGherkinIntentionsIntegrationTest.class.getClassLoader().getResourceAsStream(path),
                () -> "no resource " + path);
    }
}
