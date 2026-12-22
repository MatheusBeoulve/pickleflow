package io.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.pickleflow.gherkin.syntax.NodeKind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A feature's outline: its folding regions, which keep each region's first line in sight, and its Structure view, which
 * follows the caret.
 */
public class ExtendedGherkinOutlineIntegrationTest extends BasePlatformTestCase {

    private static final String FEATURE = """
            @smoke
            Feature: Cart
              Scenario: Pay
                Given the prices
                  | item | price |
                  | book | 12    |
                And a note
                  \"""json
                  {"paid": true}
                  \"""

              @slow
              Scenario: Refund
                Given a paid cart
            """;

    public void testARegionFoldsBelowItsFirstLineInSightAndBeforeTrailingBlankLines() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        Document document = myFixture.getEditor().getDocument();

        FoldingDescriptor[] regions = new ExtendedGherkinFoldingBuilder().buildFoldRegions(file, document, false);

        List<String> folds = foldSummaries(document, regions);
        assertEquals(List.of(
                "Feature: Cart ... Given a paid cart",
                "Scenario: Pay ... \"\"\"",
                "| item | price | ... | book | 12    |",
                "\"\"\"json ... \"\"\"",
                "Scenario: Refund ... Given a paid cart"), folds);
        assertEquals(List.of(
                NodeKind.FEATURE,
                NodeKind.SCENARIO,
                NodeKind.DATA_TABLE,
                NodeKind.DOC_STRING,
                NodeKind.SCENARIO),
                Arrays.stream(regions).map(r -> ExtendedGherkinPsi.kind(r.getElement().getPsi())).toList());
    }

    public void testMultiLineTagBlockAndTaggedHeaderFoldIndependentlyWithoutShadowing() {
        String text = """
                # extended: true
                @Owner(
                  team = "core"
                )
                Feature: Store
                  @smoke
                  @slow
                  Rule: Refunds
                    @wip
                    Scenario: Empty
                """;
        PsiFile file = myFixture.configureByText("store.feature", text);
        Document document = myFixture.getEditor().getDocument();

        FoldingDescriptor[] regions = new ExtendedGherkinFoldingBuilder().buildFoldRegions(file, document, false);

        assertEquals(List.of(
                "@Owner( ... )",
                "Feature: Store ... Scenario: Empty",
                "@smoke ... @slow",
                "Rule: Refunds ... Scenario: Empty"), foldSummaries(document, regions));
        assertEquals(List.of(
                NodeKind.TAGS,
                NodeKind.FEATURE,
                NodeKind.TAGS,
                NodeKind.RULE),
                Arrays.stream(regions).map(r -> ExtendedGherkinPsi.kind(r.getElement().getPsi())).toList());
    }

    public void testTheStructureViewHoldsThePsiOfEachElementAndFollowsTheCaret() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE.replace("a paid cart", "a <caret>paid cart"));
        TreeBasedStructureViewBuilder builder = (TreeBasedStructureViewBuilder)
                new ExtendedGherkinStructureViewFactory().getStructureViewBuilder(file);
        assertNotNull(builder);
        StructureViewModel model = builder.createStructureViewModel(myFixture.getEditor());
        try {
            TreeElement feature = model.getRoot().getChildren()[0];
            assertEquals("Feature: Cart", text(feature));
            List<String> children = Arrays.stream(feature.getChildren()).map(ExtendedGherkinOutlineIntegrationTest::text)
                    .toList();
            assertEquals(List.of("@smoke", "Scenario: Pay", "Scenario: Refund"), children);

            TreeElement refund = feature.getChildren()[2];
            assertEquals("the tags it inherits", "@smoke", refund.getPresentation().getLocationString());
            Object value = ((StructureViewTreeElement) refund).getValue();
            assertEquals(NodeKind.SCENARIO, ExtendedGherkinPsi.kind((PsiElement) value));

            assertEquals("the scenario the caret is in", value, model.getCurrentEditorElement());
        } finally {
            Disposer.dispose(model);
        }
    }

    private static List<String> foldSummaries(Document document, FoldingDescriptor[] regions) {
        List<String> folds = new ArrayList<>();
        for (FoldingDescriptor region : regions) {
            int line = document.getLineNumber(region.getRange().getStartOffset());
            String kept = document.getText().substring(document.getLineStartOffset(line),
                    region.getRange().getStartOffset());
            String folded = region.getRange().substring(document.getText());
            folds.add(kept.strip() + " " + region.getPlaceholderText() + " "
                    + folded.substring(folded.lastIndexOf('\n') + 1).strip());
        }
        return folds;
    }

    private static @Nullable String text(TreeElement element) {
        ItemPresentation presentation = element.getPresentation();
        return presentation.getPresentableText();
    }
}
