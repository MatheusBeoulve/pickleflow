package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * How much work the glue and the features' analyses take: what is read once and kept, what is read again after which
 * change, and which feature files a search for usages analyzes. Each test counts the reads and analyses it causes.
 */
public class PickleFlowGlueCachingIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final String CART_STEPS = """
            package demo;
            import io.github.pickleflow.glue.annotation.api.*;
            public class CartSteps {
                @Given("the cart is ready")
                public void ready() {}
                @Given("the shop is open")
                public void open() {}
            }
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
    }

    public void testTypingInAMethodBodyKeepsTheGlueAndEveryFeaturesAnalysis() {
        PsiClass glue = myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Ready
                    Given the cart is ready
                """);
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(getProject());
        service.analyze(feature);
        long reads = PsiModuleGlue.reads();
        long analyses = ExtendedGherkinLanguageService.analyses();

        long tracked = JavaGlueModificationTracker.getInstance(getProject()).getModificationCount();
        edit(glue.getContainingFile(), "public void ready() {}", "public void ready() { int typed = 1; }");
        assertEquals("a body is no glue", tracked,
                JavaGlueModificationTracker.getInstance(getProject()).getModificationCount());
        assertSame("the feature's analysis is kept", service.analyze(feature), service.analyze(feature));
        assertEquals("nor the feature analyzed again", analyses, ExtendedGherkinLanguageService.analyses());
        assertEquals("nor the glue read again", reads, PsiModuleGlue.reads());

        edit(feature, "Scenario: Ready", "Scenario: Ready now");
        service.analyze(feature);
        assertEquals("editing a feature reads no glue", reads, PsiModuleGlue.reads());

        edit(glue.getContainingFile(), "the cart is ready", "the cart is full");
        service.analyze(feature);
        assertEquals("a step's pattern is glue: it is read again", reads + 1, PsiModuleGlue.reads());
        assertNull("and the feature no longer matches it",
                Objects.requireNonNull(feature.findReferenceAt(feature.getText().indexOf("the cart"))).resolve());
    }

    public void testFeaturePackagesShareOneReadOfTheModulesGlue() {
        myFixture.addClass(CART_STEPS);
        myFixture.addClass("""
                package north;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class NorthSteps {
                    @Given("the north door is open")
                    public void door() {}
                }
                """);
        PsiFile north = myFixture.addFileToProject("north/north.feature", """
                Feature: North
                  Scenario: Door
                    Given the north door is open
                    Given the cart is ready
                """);
        PsiFile south = myFixture.addFileToProject("south/south.feature", """
                Feature: South
                  Scenario: Door
                    Given the north door is open
                    Given the cart is ready
                """);
        long reads = PsiModuleGlue.reads();

        assertNotNull("package glue reaches its own package",
                Objects.requireNonNull(north.findReferenceAt(north.getText().indexOf("north door"))).resolve());
        assertNotNull(Objects.requireNonNull(north.findReferenceAt(north.getText().indexOf("the cart"))).resolve());
        assertNotNull(Objects.requireNonNull(south.findReferenceAt(south.getText().indexOf("the cart"))).resolve());
        assertTrue("and is out of reach of another one's, which is told so",
                ExtendedGherkinLanguageService.getInstance(getProject()).analyze(south).unavailable()
                        .stepAt(ExtendedGherkinLanguageService.getInstance(getProject()).analyze(south).tree(),
                                south.getText().indexOf("north door")).isPresent());
        assertEquals("two packages, one read of the module's glue", reads + 1, PsiModuleGlue.reads());
    }

    public void testFindingAStepsUsagesAnalyzesOnlyTheFeaturesHoldingItsWords() {
        PsiClass glue = myFixture.addClass(CART_STEPS);
        for (int i = 0; i < 2; i++) {
            myFixture.addFileToProject("ready" + i + ".feature", """
                    Feature: Cart
                      Scenario: Ready
                        Given the cart is ready
                    """);
        }
        for (int i = 0; i < 3; i++) {
            myFixture.addFileToProject("open" + i + ".feature", """
                    Feature: Shop
                      Scenario: Open
                        Given the shop is open
                    """);
        }
        PsiMethod ready = glue.findMethodsByName("ready", false)[0];
        long analyses = ExtendedGherkinLanguageService.analyses();

        List<PsiReference> usages = new ArrayList<>();
        JavaGlueUsages.process(ready, GlobalSearchScope.projectScope(getProject()),
                reference -> usages.add(reference));

        assertEquals(2, usages.size());
        assertEquals("the features without 'ready' are not analyzed", analyses + 2,
                ExtendedGherkinLanguageService.analyses());
    }

    public void testAStepPatternsWordIsOneEveryStepItMatchesHolds() {
        assertEquals("cart", JavaGlueUsages.literalWord("I add {int} of {sku} to the cart"));
        assertEquals("a placeholder's name is no word of the step", "pay",
                JavaGlueUsages.literalWord("I pay {amount} now"));
        assertEquals("nor a word a value runs into", "items",
                JavaGlueUsages.literalWord("{count}apples in {basket} items"));
        assertEquals("nor one of the other notation", "total", JavaGlueUsages.literalWord("the total is $amount"));
        assertNull("too short to narrow anything", JavaGlueUsages.literalWord("I {verb} it"));
        assertEquals("a word is whole, as the word index holds it, letters beyond ASCII and all", "concluída",
                JavaGlueUsages.literalWord("a ação concluída"));
    }

    public void testTheWordsLookedForAreTheGlueRulesReadingOfTheGlue() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                @io.github.pickleflow.gherkin.annotation.api.Meta(value = "Vip", aliases = "Gold")
                public @interface Customer {}
                """);
        PsiClass steps = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CheckoutSteps {
                    @Given("I check out {int} carts")
                    public void checkout(int carts) {}
                    @Given(value = "^I pay (\\d+)$", \
                    patternKind = io.github.pickleflow.gherkin.model.step.StepType.PatternKind.REGEX)
                    public void pay(int amount) {}
                    public void helper() {}
                }
                """);

        assertEquals("a tag type is written by its name and its aliases", List.of("Vip", "Gold"),
                List.copyOf(JavaGlueUsages.words(tag)));
        assertEquals("a step definition's pattern holds a word", List.of("check"),
                List.copyOf(JavaGlueUsages.words(steps.findMethodsByName("checkout", false)[0])));
        assertTrue("a regular expression may match without any word",
                JavaGlueUsages.words(steps.findMethodsByName("pay", false)[0]).isEmpty());
        assertTrue("a method the rules read as no step has none",
                JavaGlueUsages.words(steps.findMethodsByName("helper", false)[0]).isEmpty());
    }

    public void testAJavaFileChangedOnDiskIsGlueChanged() throws IOException {
        VirtualFile unloaded = myFixture.getTempDirFixture().createFile("demo/MoreSteps.java", CART_STEPS
                .replace("CartSteps", "MoreSteps"));
        VirtualFile loaded = myFixture.getTempDirFixture().createFile("demo/OtherSteps.java", CART_STEPS
                .replace("CartSteps", "OtherSteps"));
        assertNotNull(PsiManager.getInstance(getProject()).findFile(loaded));
        JavaGlueModificationTracker tracker = JavaGlueModificationTracker.getInstance(getProject());

        long tracked = tracker.getModificationCount();
        WriteAction.run(() -> VfsUtil.saveText(unloaded, CART_STEPS.replace("CartSteps", "MoreSteps")
                .replace("the shop is open", "the shop is closed")));
        assertTrue("a file whose tree is not loaded, as a checkout changes it", tracker.getModificationCount() > tracked);

        tracked = tracker.getModificationCount();
        WriteAction.run(() -> VfsUtil.saveText(loaded, CART_STEPS.replace("CartSteps", "OtherSteps")
                .replace("the shop is open", "the shop is closed")));
        assertTrue("a loaded file reloaded from disk", tracker.getModificationCount() > tracked);
    }

    private void edit(PsiFile file, String text, String replacement) {
        Document document = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull(document);
        int at = document.getText().indexOf(text);
        assertTrue(text, at >= 0);
        WriteCommandAction.runWriteCommandAction(getProject(),
                () -> document.replaceString(at, at + text.length(), replacement));
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
    }
}
