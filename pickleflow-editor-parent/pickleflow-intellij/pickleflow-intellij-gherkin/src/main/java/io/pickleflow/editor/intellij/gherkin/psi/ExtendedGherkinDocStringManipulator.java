package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.AbstractElementManipulator;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.IncorrectOperationException;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;
import org.jetbrains.annotations.NotNull;

/**
 * Replaces DocString body fragments by reparsing an updated DocString node cleanly via {@link PsiFileFactory}, refusing
 * content that would not stay inside the DocString, such as its own closing fence.
 */
public final class ExtendedGherkinDocStringManipulator extends AbstractElementManipulator<ExtendedGherkinDocStringElement> {

    @Override
    public ExtendedGherkinDocStringElement handleContentChange(@NotNull ExtendedGherkinDocStringElement element,
                                                              @NotNull TextRange range,
                                                              @NotNull String newContent)
            throws IncorrectOperationException {
        String full = element.getText();
        String updatedDocString = full.substring(0, range.getStartOffset())
                + newContent
                + full.substring(range.getEndOffset());
        String synthetic = "Feature: F\n  Scenario: S\n    Given x\n" + updatedDocString;
        PsiFile dummy = PsiFileFactory.getInstance(element.getProject())
                .createFileFromText("dummy.feature", ExtendedGherkinLanguage.INSTANCE, synthetic);
        ExtendedGherkinDocStringElement replacement =
                PsiTreeUtil.findChildOfType(dummy, ExtendedGherkinDocStringElement.class);
        if (replacement == null || !replacement.getText().equals(updatedDocString)) {
            throw new IncorrectOperationException("The edit would not stay inside the DocString");
        }
        return (ExtendedGherkinDocStringElement) element.replace(replacement);
    }

    @Override
    public @NotNull TextRange getRangeInElement(@NotNull ExtendedGherkinDocStringElement element) {
        TextRange range = element.contentTextRange();
        return range != null ? range : TextRange.EMPTY_RANGE;
    }
}
