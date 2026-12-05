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
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Provides code-folding ranges across Features, Rules, Backgrounds, Scenarios, Examples, Tables, DocStrings, and tags.
 */
public final class ExtendedGherkinFoldingBuilder extends FoldingBuilderEx implements DumbAware {

    @Override
    public FoldingDescriptor @NotNull [] buildFoldRegions(@NotNull PsiElement root,
                                                          @NotNull Document document,
                                                          boolean quick) {
        PsiFile file = root.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return FoldingDescriptor.EMPTY_ARRAY;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        List<DocumentOutline.Fold> folds = DocumentOutline.folds(analysis.tree());
        int maxLen = document.getTextLength();
        List<FoldingDescriptor> descriptors = new ArrayList<>(folds.size());
        for (DocumentOutline.Fold fold : folds) {
            int start = Math.max(0, Math.min(fold.offset(), maxLen));
            int end = Math.max(start, Math.min(fold.end(), maxLen));
            if (end > start) {
                descriptors.add(new FoldingDescriptor(root.getNode(), TextRange.create(start, end)));
            }
        }
        return descriptors.toArray(FoldingDescriptor.EMPTY_ARRAY);
    }

    @Override
    public @Nullable String getPlaceholderText(@NotNull ASTNode node) {
        return "...";
    }

    @Override
    public boolean isCollapsedByDefault(@NotNull ASTNode node) {
        return false;
    }
}
