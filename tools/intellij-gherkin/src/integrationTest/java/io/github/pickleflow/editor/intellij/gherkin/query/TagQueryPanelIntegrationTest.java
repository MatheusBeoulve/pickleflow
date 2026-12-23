package io.github.pickleflow.editor.intellij.gherkin.query;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The Tag Query tool window: the scenarios a query selects as it is typed, why a query is invalid, and the scenarios
 * again once a feature changes.
 */
public class TagQueryPanelIntegrationTest extends BasePlatformTestCase {

    private TagQueryPanel panel;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.addFileToProject("fast.feature", """
                Feature: Fast
                  @smoke
                  Scenario: Pay
                    Given a cart
                """);
        myFixture.addFileToProject("slow.feature", """
                Feature: Slow
                  @wip
                  Scenario: Refund
                    Given a paid cart
                """);
        panel = new TagQueryPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
    }

    public void testABlankQuerySelectsEveryScenario() {
        search("");

        assertEquals("2 scenarios match", panel.statusText());
        assertEquals(List.of("Pay", "Refund"), hits());
    }

    public void testAQuerySelectsTheScenariosItsTagsAre() {
        search("@smoke");

        assertEquals("1 scenario matches", panel.statusText());
        assertEquals(List.of("Pay"), hits());
    }

    public void testAnInvalidQuerySelectsNothingAndSaysWhy() {
        search("@smoke and");

        assertTrue(panel.statusText(), panel.statusText().startsWith("Invalid query: "));
        assertEquals(List.of(), hits());
    }

    public void testAChangedFeatureRunsTheQueryAgain() {
        search("@smoke");
        PsiFile slow = myFixture.configureFromTempProjectFile("slow.feature");
        Document document = Objects.requireNonNull(PsiDocumentManager.getInstance(getProject()).getDocument(slow));

        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.replaceString(document.getText().indexOf("@wip"), document.getText().indexOf("@wip") + 4,
                    "@smoke");
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });
        PlatformTestUtil.waitForPromise(panel.searching());

        assertEquals(List.of("Pay", "Refund"), hits());
    }

    private void search(String query) {
        panel.queryField().setText(query);
        PlatformTestUtil.waitForPromise(panel.searching());
    }

    private List<String> hits() {
        List<String> names = new ArrayList<>();
        for (int i = 0; panel.hitAt(i) != null; i++) {
            names.add(Objects.requireNonNull(panel.hitAt(i)).target().name());
        }
        return names;
    }
}
