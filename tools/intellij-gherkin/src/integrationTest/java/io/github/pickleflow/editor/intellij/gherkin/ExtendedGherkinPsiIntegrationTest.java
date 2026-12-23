package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.PsiTodoSearchHelper;
import com.intellij.psi.search.TodoItem;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;

import java.util.ArrayList;
import java.util.List;

/**
 * The PSI of a feature: comments are comments, wherever they are, and each composite element is a syntax node of the
 * syntax module's tree, spanning exactly its range.
 */
public class ExtendedGherkinPsiIntegrationTest extends BasePlatformTestCase {

    /** Comments in every place a feature may have one, the last one without a line break after it. */
    private static final String FEATURE = """
            # extended: true
            # before everything
            @smoke
            # between tags and their feature
            Feature: Cart
              # in the description
              The cart holds items.
              # TODO price the cart

              Background:
                Given a shop
                # after the last step of a background

              @slow @Retry(max = 2)
              Scenario Outline: Pay <count>
                # before a step
                Given <count> items
                  | item |
                  # inside a table
                  | book |
                When paying
                # at the end of a scenario

                Examples:
                  | count |
                  | 2     |
            # at the end of the text""";

    public void testEveryCommentIsAPsiCommentButDirectivesAreNot() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);

        List<String> comments = PsiTreeUtil.findChildrenOfType(file, PsiComment.class).stream()
                .map(PsiElement::getText)
                .map(String::strip)
                .toList();

        assertEquals(List.of(
                "# before everything",
                "# between tags and their feature",
                "# in the description",
                "# TODO price the cart",
                "# after the last step of a background",
                "# before a step",
                "# inside a table",
                "# at the end of a scenario",
                "# at the end of the text"), comments);
    }

    public void testEachCompositeElementSpansItsSyntaxNodeExactly() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);

        assertEquals(describe(tree.root()), describe(file.getNode()));
    }

    public void testATodoCommentIsATodoItem() {
        PsiFile file = myFixture.configureByText("cart.feature", FEATURE);

        TodoItem[] items = PsiTodoSearchHelper.getInstance(getProject()).findTodoItems(file);

        assertEquals(1, items.length);
        assertEquals("TODO price the cart", items[0].getTextRange().substring(file.getText()));
    }

    /** Each syntax node as {@code KIND[offset, end)}, nested in its parent's, in order. */
    private static List<String> describe(SyntaxNode node) {
        List<String> described = new ArrayList<>();
        for (SyntaxNode child : node.nodes()) {
            described.add(child.kind() + "[" + child.offset() + ", " + child.end() + ")");
            described.addAll(describe(child).stream().map(inner -> "  " + inner).toList());
        }
        return described;
    }

    /** Each composite PSI element as {@code KIND[offset, end)}, nested as {@link #describe(SyntaxNode)} does. */
    private static List<String> describe(ASTNode node) {
        List<String> described = new ArrayList<>();
        for (ASTNode child : node.getChildren(null)) {
            if (child.getPsi() instanceof ExtendedGherkinElement) {
                String kind = child.getElementType().toString().substring("NODE_".length());
                described.add(kind + "[" + child.getStartOffset() + ", " + (child.getStartOffset() + child.getTextLength())
                        + ")");
                described.addAll(describe(child).stream().map(inner -> "  " + inner).toList());
            }
        }
        return described;
    }
}
