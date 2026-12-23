package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

/**
 * Placeholders (such as {@code {shopname}}) inside Java step annotations ({@code @Step}, {@code @Given}, etc.) have
 * documentation of their own, link to their {@code @ParameterType} declaration's Java documentation, and support
 * Ctrl+Click / Go to Declaration without breaking method renames.
 */
public class PickleFlowStepPatternDocIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final String SHOP_STEPS = """
            package demo;
            import io.github.pickleflow.glue.annotation.api.*;
            public class ShopSteps {
                /** Parses a coffee shop name. */
                @ParameterType(value = "{shopname}", regexps = "[a-zA-Z ]+",
                        description = "A coffee shop name", example = "Blue Bottle")
                public String shopName(String raw) { return raw; }

                @Step("i go to the coffee shop {shopname}")
                public void visit(String shopname) {}

                @Given("I order {int} cups")
                public void order(int count) {}

                @Given("I say \\"hi\\" at {shopname}")
                public void greet(String shopname) {}

                @Given("unlock {secret}")
                public void unlock(String secret) {}
            }
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
        myFixture.addClass("""
                package other;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class SecretTypes {
                    @ParameterType(value = "{secret}", regexps = "[a-z]+",
                            description = "A package-private secret")
                    public String secret(String raw) { return raw; }
                }
                """);
        myFixture.configureByText("ShopSteps.java", SHOP_STEPS);
    }

    public void testCustomParameterTypePlaceholderDocsLinkAndNavigationInStepAnnotation() {
        String fileText = myFixture.getFile().getText();
        int stepLine = fileText.indexOf("@Step(");
        int offset = fileText.indexOf("{shopname}", stepLine) + 2;
        HoverDocs hover = HoverDocs.at(myFixture, offset);

        assertEquals("{shopname}", hover.title());
        String text = hover.text();
        assertTrue(text, text.startsWith("{shopname} : String\nA coffee shop name\n"));
        assertTrue(text, text.contains("Matches:\n[a-zA-Z ]+\n"));
        assertTrue(text, text.contains("Example:\nBlue Bottle\n"));
        assertTrue(text, text.contains("Declared by:\nshopName(String) of demo.ShopSteps\n"));

        String hint = hover.hint();
        assertNotNull(hint);
        assertTrue(hint, hint.contains("{shopname}") && hint.contains("shopName(String)"));

        HoverDocs methodDoc = hover.follow("shopName(String)");
        assertEquals("shopName(String)", methodDoc.title());
        assertTrue(methodDoc.text(), methodDoc.text().contains("Parses a coffee shop name."));

        assertEquals("ShopSteps.java:shopName(String raw) { return raw; }", hover.jumpToSource(getProject()));

        PsiReference ref = myFixture.getFile().findReferenceAt(offset);
        assertNotNull("Ctrl+Click reference on {shopname}", ref);
        PsiElement resolved = ref.resolve();
        assertTrue(resolved instanceof PsiMethod);
        assertEquals("shopName", ((PsiMethod) resolved).getName());

        myFixture.renameElement(resolved, "coffeeShop");
        assertTrue("renaming converter method keeps {shopname} intact",
                myFixture.getFile().getText().contains("@Step(\"i go to the coffee shop {shopname}\")"));
    }

    public void testBuiltInPlaceholderInStepAnnotationShowsDocsWithoutDeclarationLink() {
        int offset = offsetOf("{int}", 1);
        HoverDocs hover = HoverDocs.at(myFixture, offset);

        assertEquals("{int}", hover.title());
        String text = hover.text();
        assertTrue(text, text.startsWith("{int} : int\n"));
        assertTrue(text, text.contains("Matches:\n-?\\d+\n"));
        assertFalse(text, text.contains("Declared by:"));
        assertNull("built-in {int} has no source declaration", hover.jumpToSource(getProject()));
        PsiReference ref = myFixture.getFile().findReferenceAt(offset);
        assertTrue("built-in {int} has no Ctrl+Click target", ref == null || ref.resolve() == null);
    }

    public void testPlainTextInsideStepAnnotationHasNoParameterDocs() {
        String fileText = myFixture.getFile().getText();
        int stepLine = fileText.indexOf("@Step(");
        int offset = fileText.indexOf("coffee", stepLine) + 2;
        assertNull(StepPatternDocTarget.at(myFixture.getFile(), offset));
        PsiReference ref = myFixture.getFile().findReferenceAt(offset);
        assertTrue("plain text resolves nowhere", ref == null || ref.resolve() == null);
    }

    public void testEscapedQuotesBeforePlaceholderStillResolveDocsAndReference() {
        String text = myFixture.getFile().getText();
        int line = text.indexOf("I say");
        int offset = text.indexOf("{shopname}", line) + 2;

        HoverDocs hover = HoverDocs.at(myFixture, offset);
        assertEquals("{shopname}", hover.title());
        assertEquals("shopName(String)", hover.follow("shopName(String)").title());

        PsiReference ref = myFixture.getFile().findReferenceAt(offset);
        assertNotNull(ref);
        PsiElement resolved = ref.resolve();
        assertTrue(resolved instanceof PsiMethod);
        assertEquals("shopName", ((PsiMethod) resolved).getName());
    }

    public void testOutOfReachParameterTypeShowsWarningAndNavigatesToDeclaration() {
        int offset = offsetOf("{secret}", 2);
        HoverDocs hover = HoverDocs.at(myFixture, offset);

        assertEquals("{secret}", hover.title());
        String text = hover.text();
        assertTrue(text, text.contains("A package-private secret"));
        assertTrue(text, text.contains("cannot serve"));
        assertTrue(text, text.contains("Matches:\n[a-z]+\n"));
        assertTrue(text, text.contains("Declared by:\nsecret(String) of other.SecretTypes\n"));

        assertEquals("secret(String)", hover.follow("secret(String)").title());

        PsiReference ref = myFixture.getFile().findReferenceAt(offset);
        assertNotNull(ref);
        PsiElement resolved = ref.resolve();
        assertTrue(resolved instanceof PsiMethod);
        PsiClass owner = ((PsiMethod) resolved).getContainingClass();
        assertNotNull(owner);
        assertEquals("other.SecretTypes", owner.getQualifiedName());
    }

    private int offsetOf(String snippet, int delta) {
        int at = myFixture.getFile().getText().indexOf(snippet);
        assertTrue(snippet, at >= 0);
        return at + delta;
    }
}
