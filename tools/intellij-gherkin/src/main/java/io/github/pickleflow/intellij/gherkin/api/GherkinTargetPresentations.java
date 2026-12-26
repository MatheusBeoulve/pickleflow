package io.github.pickleflow.intellij.gherkin.api;

import com.intellij.navigation.ItemPresentation;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.editor.Document;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.platform.backend.presentation.TargetPresentationBuilder;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;

/**
 * How a feature-file element reads as a row of the platform's target popup, for host-language plugins that lead into
 * features: its own line, such as {@code Given a cart} or {@code @smoke}, and at the right its file and line, such as
 * {@code cart.feature:12}.
 */
@SuppressWarnings("UnstableApiUsage") // TargetPresentation is the platform's presentation of navigation targets
public final class GherkinTargetPresentations {

    private GherkinTargetPresentations() {}

    /**
     * Requires a read action.
     *
     * @param element an element of a feature file
     * @return how it reads as a row of a target popup
     */
    public static TargetPresentation of(PsiElement element) {
        String text = firstLine(element);
        TargetPresentationBuilder builder = TargetPresentation.builder(text.isEmpty() ? element.toString() : text);
        PsiFile file = element.getContainingFile();
        if (file != null) {
            Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
            String location = document == null ? file.getName()
                    : file.getName() + ":" + (document.getLineNumber(element.getTextOffset()) + 1);
            builder = builder.locationText(location, file.getFileType().getIcon());
        }
        return builder.presentation();
    }

    private static String firstLine(PsiElement element) {
        ItemPresentation presentation = element instanceof NavigationItem item ? item.getPresentation() : null;
        String text = presentation != null ? presentation.getPresentableText() : null;
        if (text == null) {
            text = element.getText();
        }
        text = text.strip();
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline).strip();
    }
}
