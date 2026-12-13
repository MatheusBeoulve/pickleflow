package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.lang.folding.FoldingBuilderEx;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Folds the regions {@link DocumentOutline#folds} finds (Features, Rules, Backgrounds, Scenarios, Examples, tables,
 * DocStrings, descriptions and tag blocks) below their first line, which stays in sight: a header's keyword line, a
 * table's first row, a DocString's opening fence. A region whose rest is blank is not folded.
 */
public final class ExtendedGherkinFoldingBuilder extends FoldingBuilderEx implements DumbAware {

    private static final String PLACEHOLDER = "...";

    @Override
    public FoldingDescriptor @NotNull [] buildFoldRegions(@NotNull PsiElement root,
                                                          @NotNull Document document,
                                                          boolean quick) {
        PsiFile file = root.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return FoldingDescriptor.EMPTY_ARRAY;
        }
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);
        CharSequence text = document.getImmutableCharSequence();
        List<FoldingDescriptor> descriptors = new ArrayList<>();
        for (DocumentOutline.Fold fold : DocumentOutline.folds(tree)) {
            TextRange range = foldedRange(tree, fold, text);
            if (range != null) {
                descriptors.add(new FoldingDescriptor(root.getNode(), range, null, PLACEHOLDER));
            }
        }
        return descriptors.toArray(FoldingDescriptor.EMPTY_ARRAY);
    }

    /**
     * From the end of the region's first line in sight to the end of its last non-blank line, or {@code null} if that
     * is empty.
     */
    static @Nullable TextRange foldedRange(SyntaxTree tree, DocumentOutline.Fold fold, CharSequence text) {
        int end = Math.min(fold.end(), text.length());
        while (end > fold.offset() && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int start = lineEnd(text, firstLineInSight(tree, fold));
        return start < end ? TextRange.create(start, end) : null;
    }

    /** Where the line to keep in sight is: a header's keyword, which follows its tags; else the region's start. */
    private static int firstLineInSight(SyntaxTree tree, DocumentOutline.Fold fold) {
        for (SyntaxNode node : tree.nodesAt(fold.offset())) {
            if (node.kind() == fold.kind() && node.offset() == fold.offset()) {
                SyntaxToken keyword = header(fold.kind()) ? node.keyword() : null;
                return keyword != null ? keyword.offset() : fold.offset();
            }
        }
        return fold.offset();
    }

    private static boolean header(NodeKind kind) {
        return switch (kind) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> true;
            default -> false;
        };
    }

    private static int lineEnd(CharSequence text, int offset) {
        int end = Math.max(0, Math.min(offset, text.length()));
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
            end++;
        }
        return end;
    }

    @Override
    public @Nullable String getPlaceholderText(@NotNull ASTNode node) {
        return PLACEHOLDER;
    }

    @Override
    public boolean isCollapsedByDefault(@NotNull ASTNode node) {
        return false;
    }
}
