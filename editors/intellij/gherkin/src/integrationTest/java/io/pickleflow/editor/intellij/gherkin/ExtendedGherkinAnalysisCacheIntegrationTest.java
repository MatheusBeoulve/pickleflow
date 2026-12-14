package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinSettings;
import io.pickleflow.editor.intellij.gherkin.settings.TagPolicy;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A feature file's analysis is computed once and reused until the file, the contributed glue, or the service's
 * settings change.
 */
public class ExtendedGherkinAnalysisCacheIntegrationTest extends BasePlatformTestCase {

    private static final String FEATURE = """
            Feature: Cart
              Scenario: Fill
                Given an empty cart
                When an item is added
                Then the cart has one item
            """;

    private final SimpleModificationTracker glue = new SimpleModificationTracker();
    private final AtomicInteger contributions = new AtomicInteger();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new CountingContributor()),
                getTestRootDisposable());
    }

    public void testAnalysisIsReusedWhileNothingChanges() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);

        ExtendedGherkinLanguageService.ResolvedAnalysis first = service().analyze(file);

        assertSame(first, service().analyze(file));
        assertEquals(1, contributions.get());
    }

    public void testStepReferencesShareOneAnalysis() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        service().analyze(file);

        for (ExtendedGherkinStepElement step : PsiTreeUtil.findChildrenOfType(file, ExtendedGherkinStepElement.class)) {
            assertTrue(step.getReferences().length > 0);
        }

        assertEquals("every step reused the cached analysis", 1, contributions.get());
    }

    public void testEditingTheFileReanalyzesIt() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        ExtendedGherkinLanguageService.ResolvedAnalysis before = service().analyze(file);

        Document document = myFixture.getEditor().getDocument();
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.insertString(document.getTextLength(), "    And the total is shown\n");
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });
        ExtendedGherkinLanguageService.ResolvedAnalysis after = service().analyze(file);

        assertNotSame(before, after);
        assertTrue(after.tree().text().contains("the total is shown"));
    }

    public void testGlueChangeReanalyzesTheFile() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        ExtendedGherkinLanguageService.ResolvedAnalysis before = service().analyze(file);

        glue.incModificationCount();

        assertNotSame(before, service().analyze(file));
        assertEquals(2, contributions.get());
    }

    public void testTagPolicyChangeReanalyzesTheFile() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        ExtendedGherkinLanguageService.ResolvedAnalysis lenient = service().analyze(file);
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(getProject());

        settings.update(new TagPolicy(TagPolicy.Strictness.ERROR, false), false,
                ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        try {
            ExtendedGherkinLanguageService.ResolvedAnalysis strict = service().analyze(file);
            assertNotSame(lenient, strict);
            assertTrue(strict.language().strictTags());
        } finally {
            settings.update(new TagPolicy(TagPolicy.Strictness.OFF, false), false,
                    ExtendedGherkinSettings.DEFAULT_PROPERTIES_FILE);
        }
        assertFalse(service().analyze(file).language().strictTags());
    }

    public void testTheTreeThePsiWasBuiltFromIsTheOneAnalyzed() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        long built = ExtendedGherkinParses.parses();

        ExtendedGherkinLanguageService.ResolvedAnalysis analysis = service().analyze(file);

        assertSame("syntax-only features and the analysis share the tree",
                ExtendedGherkinLanguageService.parseSyntaxOnly(file), analysis.tree());
        assertEquals("neither parses the file again", built, ExtendedGherkinParses.parses());
    }

    public void testAnEditParsesTheFileOnce() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        service().analyze(file);
        long before = ExtendedGherkinParses.parses();

        Document document = myFixture.getEditor().getDocument();
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.insertString(document.getTextLength(), "    And the total is shown\n");
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });
        ExtendedGherkinLanguageService.ResolvedAnalysis after = service().analyze(file);
        ExtendedGherkinLanguageService.parseSyntaxOnly(file);

        assertTrue(after.tree().text().contains("the total is shown"));
        assertEquals("the PSI's parse, and no other", before + 1, ExtendedGherkinParses.parses());
    }

    private ExtendedGherkinLanguageService service() {
        return ExtendedGherkinLanguageService.getInstance(getProject());
    }

    /** Contributes no glue, counting how often it is asked; its tracker is {@link #glue}. */
    private final class CountingContributor implements GherkinGlueContributor {

        @Override
        public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
            contributions.incrementAndGet();
            return GherkinGlueSnapshot.EMPTY;
        }

        @Override
        public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
            return glue;
        }
    }
}
