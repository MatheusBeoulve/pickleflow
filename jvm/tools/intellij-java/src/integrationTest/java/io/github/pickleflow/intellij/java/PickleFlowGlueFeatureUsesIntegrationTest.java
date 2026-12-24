package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider;
import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProviders;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.hints.codeVision.DaemonBoundCodeVisionProvider;
import com.intellij.lang.java.JavaLanguage;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A glue declaration's gutter icon and Code Vision hint show one value: the same text, the same popup with the same
 * rows, worked out once for both, and each kind can be turned off on its own in both places.
 */
public class PickleFlowGlueFeatureUsesIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final ExtensionPointName<DaemonBoundCodeVisionProvider> CODE_VISION =
            ExtensionPointName.create("com.intellij.codeInsight.daemonBoundCodeVisionProvider");
    private static final ExtensionPointName<CodeVisionGroupSettingProvider> CODE_VISION_GROUPS =
            ExtensionPointName.create("com.intellij.config.codeVisionGroupSettingProvider");

    private static final String FEATURE = """
            # extended: true
            @Smoke
            Feature: Cart

              @Smoke
              Scenario: Add
                Given I add ABC-1234 to the cart
                And the catalog has:
                  | sku      |
                  | ABC-1234 |
                And the payload is:
                  ```json
                  {}
                  ```

              Scenario Outline: Add some
                Given I add <item> to the cart
                And the catalog has:
                  | sku      |
                  | XYZ-9876 |
                And the payload is:
                  ```json
                  []
                  ```

                Examples:
                  | item     |
                  | GHI-5555 |
            """;

    private static final String GLUE = """
            package demo;
            import io.github.pickleflow.glue.annotation.api.*;
            import java.util.List;
            public class CartGlue {
                public record Item(String sku) {}
                public record Payload(String body) {}
                @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                public String sku(String raw) { return raw; }
                @DataTableType
                public List<Item> items(io.github.pickleflow.gherkin.model.DataTable table) { return List.of(); }
                @DocStringType("json")
                public Payload json(String raw) { return new Payload(raw); }
                @Given("I add {sku} to the cart")
                public void add(String sku) {}
                @Given("the catalog has:")
                public void catalog(List<Item> items) {}
                @Given("the payload is:")
                public void payload(Payload payload) {}
                @Around(scope = "scenario")
                public void timed(io.github.pickleflow.platform.api.Execution run) {}
            }
            """;

    private PsiFile feature;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Middleware {}
                """);
        myFixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface PolicyBy {
                    Class<? extends io.github.pickleflow.platform.api.Middleware> value();
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.PolicyBy;
                @Meta
                @PolicyBy(RetryPolicy.class)
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                public final class RetryPolicy implements io.github.pickleflow.platform.api.Middleware {
                    public RetryPolicy(Smoke tag) {}
                }
                """);
        feature = myFixture.addFileToProject("cart.feature", FEATURE);
    }

    public void testTheGutterIconAndTheCodeVisionHintOfEachKindAgree() {
        PsiFile glue = myFixture.configureByText("CartGlue.java", GLUE);
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("add", "2 feature steps");
        labels.put("sku", "1 feature step, 1 Examples value");
        labels.put("items", "2 feature steps");
        labels.put("json", "2 feature steps");
        labels.put("timed", "wraps 2 scenarios");
        for (Map.Entry<String, String> expected : labels.entrySet()) {
            assertAgree(glue, expected.getKey(), expected.getValue());
        }

        assertAgree(myFixture.findClass("demo.Smoke").getContainingFile(), "Smoke", "2 feature tags");
        assertAgree(myFixture.findClass("demo.RetryPolicy").getContainingFile(), "RetryPolicy", "2 feature tags");
    }

    public void testWithOneUseBothClicksGoStraightToIt() {
        PsiFile glue = myFixture.configureByText("ShopGlue.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class ShopGlue {
                    @Given("the shop is open")
                    public void <caret>open() {}
                }
                """);
        myFixture.addFileToProject("shop.feature", """
                Feature: Shop
                  Scenario: Visit
                    Given the shop is open
                """);
        PsiElement open = declarationAtCaret();
        GutterMark gutter = gutterAtCaret("open");
        assertEquals("1 feature step", gutter.getTooltipText());

        String fromGutter = landing(() -> TargetPopups.click(gutter, myFixture.getEditor()));
        myFixture.openFileInEditor(glue.getVirtualFile());
        String fromHint = landing(() -> new GlueCodeVisionProvider.Steps().handleClick(
                myFixture.getEditor(), open, TargetPopups.clickOn(myFixture.getEditor())));
        assertEquals("shop.feature:Given the shop is open", fromGutter);
        assertEquals("both land on the step", fromGutter, fromHint);
    }

    public void testAGutterIconDrawnBeforeAFeatureChangedLeadsWhereTheHintDoes() {
        PsiFile glue = myFixture.configureByText("CartGlue.java",
                GLUE.replace("public void add(", "public void <caret>add("));
        GutterMark drawn = gutterAtCaret("add");
        edit(feature, "  Scenario: Add\n", "  Scenario: Add\n    Given I add DEF-0001 to the cart\n");
        myFixture.openFileInEditor(glue.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(glue.getText().indexOf("void add(") + "void ".length());

        TargetPopups.Shown fromGutter = TargetPopups.ofGutter(drawn, myFixture.getEditor());
        assertEquals("the uses as they are when clicked", 3, fromGutter.rows().size());
        assertEquals(fromGutter, TargetPopups.open(click -> new GlueCodeVisionProvider.Steps().handleClick(
                myFixture.getEditor(), declarationAtCaret(), click), myFixture.getEditor()));
    }

    public void testEachKindIsItsOwnCodeVisionGroupNamedAsItsGutterIcon() {
        List<String> gutters = new ArrayList<>();
        for (var provider : LineMarkerProviders.getInstance().allForLanguage(JavaLanguage.INSTANCE)) {
            if (provider instanceof GlueLineMarkerProvider glue) {
                gutters.add(glue.getName());
            }
        }
        List<String> hints = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        for (DaemonBoundCodeVisionProvider provider : CODE_VISION.getExtensionList()) {
            if (provider instanceof GlueCodeVisionProvider glue) {
                hints.add(glue.getName());
                groups.add(glue.getGroupId());
            }
        }
        List<String> settings = new ArrayList<>();
        for (CodeVisionGroupSettingProvider group : CODE_VISION_GROUPS.getExtensionList()) {
            if (groups.contains(group.getGroupId())) {
                settings.add(group.getGroupName());
                assertFalse("says what it shows", group.getDescription().isBlank());
            }
        }

        assertEquals("a gutter switch per kind", GlueKind.values().length, gutters.size());
        assertEquals("a Code Vision hint per kind, named as its gutter icon", gutters, hints);
        assertEquals("each its own group, not Java's usages", GlueKind.values().length,
                groups.stream().distinct().count());
        assertEquals("each group named in Settings as its gutter icon", gutters, settings);
    }

    public void testTheGutterIconAndTheHintWorkTheirValueOutOnce() {
        PsiFile glue = myFixture.configureByText("CartGlue.java",
                GLUE.replace("public void add(", "public void <caret>add("));
        PsiElement add = declarationAtCaret();
        GlueCodeVisionProvider hint = new GlueCodeVisionProvider.Steps();

        myFixture.findGuttersAtCaret();
        long marked = GlueFeatureUses.computations();
        assertEquals("2 feature steps", hint.getHint(add, glue));
        assertEquals("the gutter icons worked theirs out, and the hint found its ready", marked,
                GlueFeatureUses.computations());

        edit(glue, "public void timed(io.github.pickleflow.platform.api.Execution run) {}",
                "public void timed(io.github.pickleflow.platform.api.Execution run) { int typed = 1; }");
        assertEquals("2 feature steps", hint.getHint(declarationAtCaret(), glue));
        assertEquals("typing in a body keeps it", marked, GlueFeatureUses.computations());

        edit(feature, "  Scenario: Add\n", "  Scenario: Add\n    Given I add DEF-0001 to the cart\n");
        assertEquals("a feature's edit is seen", "3 feature steps", hint.getHint(add, glue));
        assertEquals("worked out again once", marked + 1, GlueFeatureUses.computations());
    }

    public void testClickingTheSameGutterIconTwiceReflectsFeatureEditsWithoutMemoization() {
        PsiFile glue = myFixture.configureByText("CartGlue.java",
                GLUE.replace("public void add(", "public void <caret>add("));
        GutterMark drawn = gutterAtCaret("add");
        assertEquals(2, TargetPopups.ofGutter(drawn, myFixture.getEditor()).rows().size());

        edit(feature, "  Scenario: Add\n", "  Scenario: Add\n    Given I add DEF-0001 to the cart\n");
        myFixture.openFileInEditor(glue.getVirtualFile());
        assertEquals("the same drawn gutter icon re-reads current uses on every click",
                3, TargetPopups.ofGutter(drawn, myFixture.getEditor()).rows().size());
    }

    public void testStaleGutterAndCodeVisionClicksWhenNoUsesRemainDoNotFail() {
        PsiFile glue = myFixture.configureByText("CartGlue.java",
                GLUE.replace("public void add(", "public void <caret>add("));
        PsiElement add = declarationAtCaret();
        SmartPsiElementPointer<PsiElement> pointer = ReadAction.compute(() -> SmartPointerManager.createPointer(add));
        GutterMark drawn = gutterAtCaret("add");
        RelatedItemLineMarkerInfo<?> marker = (RelatedItemLineMarkerInfo<?>)
                ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) drawn).getLineMarkerInfo();

        edit(feature, "    Given I add ABC-1234 to the cart\n", "    Given an unrelated step\n");
        edit(feature, "    Given I add <item> to the cart\n", "    Given an unrelated step\n");
        myFixture.openFileInEditor(glue.getVirtualFile());

        assertTrue("GotoRelatedItems runs safely inside a read action",
                ReadAction.compute(marker::createGotoRelatedItems).isEmpty());
        assertTrue(ReadAction.compute(() -> GlueFeatureUses.currentTargets(pointer)).isEmpty());

        TargetPopups.click(drawn, myFixture.getEditor());
        new GlueCodeVisionProvider.Steps().handleClick(
                myFixture.getEditor(), add, TargetPopups.clickOn(myFixture.getEditor()));
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
    }

    /**
     * Puts the caret on {@code name} in {@code file}, and checks that its gutter icon and its Code Vision hint read
     * {@code label} and open the same popup with the same rows.
     */
    private void assertAgree(PsiFile file, String name, String label) {
        myFixture.openFileInEditor(file.getVirtualFile());
        String text = file.getText();
        int at = text.contains("class " + name) ? text.indexOf("class " + name) + "class ".length()
                : text.contains("@interface " + name) ? text.indexOf("@interface " + name) + "@interface ".length()
                : text.indexOf(" " + name + "(") + 1;
        myFixture.getEditor().getCaretModel().moveToOffset(at);
        PsiElement declaration = declarationAtCaret();
        GlueKind kind = GlueKind.of(declaration);
        assertNotNull(name + " is glue", kind);

        GutterMark gutter = gutterAtCaret(name);
        GlueCodeVisionProvider hint = codeVision(kind);
        assertEquals(name + ": the gutter icon's tooltip", label, gutter.getTooltipText());
        assertEquals(name + ": the Code Vision hint", label, hint.getHint(declaration, file));
        TargetPopups.Shown fromGutter = TargetPopups.ofGutter(gutter, myFixture.getEditor());
        assertEquals(name + ": both clicks open the same popup, title and rows in order", fromGutter,
                TargetPopups.open(click -> hint.handleClick(myFixture.getEditor(), declaration, click),
                        myFixture.getEditor()));
        assertFalse(name + ": the popup has a title", fromGutter.title().isBlank());
    }

    /** Runs {@code click}, waits for where it leads, and names it: the file and the text of the line landed on. */
    private String landing(Runnable click) {
        click.run();
        PlatformTestUtil.waitWithEventsDispatching("the click leads nowhere", () -> {
            Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
            return editor != null && editor.getVirtualFile() != null
                    && editor.getVirtualFile().getName().endsWith(".feature");
        }, 10);
        Editor landed = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull("no editor is selected", landed);
        Document document = landed.getDocument();
        int line = document.getLineNumber(landed.getCaretModel().getOffset());
        return landed.getVirtualFile().getName() + ":" + document.getText(new TextRange(
                document.getLineStartOffset(line), document.getLineEndOffset(line))).strip();
    }

    private GutterMark gutterAtCaret(String name) {
        List<GutterMark> gutters = myFixture.findGuttersAtCaret().stream()
                .filter(LineMarkerInfo.LineMarkerGutterIconRenderer.class::isInstance)
                .toList();
        assertEquals(name + ": one gutter icon", 1, gutters.size());
        return gutters.get(0);
    }

    private static GlueCodeVisionProvider codeVision(GlueKind kind) {
        for (DaemonBoundCodeVisionProvider provider : CODE_VISION.getExtensionList()) {
            if (provider instanceof GlueCodeVisionProvider glue
                    && glue.getGroupId().equals(kind.codeVisionGroup())) {
                return glue;
            }
        }
        throw new AssertionError("no Code Vision provider for " + kind);
    }

    private PsiElement declarationAtCaret() {
        PsiElement leaf = myFixture.getFile().findElementAt(myFixture.getEditor().getCaretModel().getOffset());
        PsiNameIdentifierOwner owner = PsiTreeUtil.getParentOfType(leaf, PsiNameIdentifierOwner.class);
        assertNotNull(owner);
        return owner;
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
