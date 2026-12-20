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
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Folds the regions {@code DocumentOutline#folds} finds (Features, Rules, Backgrounds, Scenarios, Examples, tables,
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
            TextRange range = foldedRange(fold, text);
            if (range != null) {
                descriptors.add(new FoldingDescriptor(foldNode(file, root, fold), range, null, PLACEHOLDER));
            }
        }
        return descriptors.toArray(FoldingDescriptor.EMPTY_ARRAY);
    }

    /**
     * From the end of the region's first line in sight to the end of its last non-blank line, or {@code null} if that
     * is empty.
     */
    static @Nullable TextRange foldedRange(DocumentOutline.Fold fold, CharSequence text) {
        int end = Math.min(fold.end(), text.length());
        while (end > fold.offset() && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int start = lineEnd(text, fold.offset());
        return start < end ? TextRange.create(start, end) : null;
    }

    private static @NotNull ASTNode foldNode(@NotNull PsiFile file,
                                             @NotNull PsiElement root,
                                             @NotNull DocumentOutline.Fold fold) {
        for (PsiElement current = file.findElementAt(fold.offset());
             current != null && !(current instanceof PsiFile);
             current = current.getParent()) {
            if (ExtendedGherkinPsi.kind(current) == fold.kind()) {
                return current.getNode();
            }
        }
        return root.getNode();
    }

    private static int lineEnd(CharSequence text, int offset) {
        int end = Math.max(0, Math.min(offset, text.length()));
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
            end++;
        }
        return end;
    }

    @Override
    public @NotNull String getPlaceholderText(@NotNull ASTNode node) {
        return PLACEHOLDER;
    }

    @Override
    public boolean isCollapsedByDefault(@NotNull ASTNode node) {
        return false;
    }
}
