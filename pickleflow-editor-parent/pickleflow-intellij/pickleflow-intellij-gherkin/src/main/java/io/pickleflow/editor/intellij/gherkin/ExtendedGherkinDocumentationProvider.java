package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Hovers;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Renders hover documentation for {@code @Meta} tags, attributes, matched steps, outline parameters, variables, and
 * directives directly from {@link Hovers}.
 */
public final class ExtendedGherkinDocumentationProvider extends AbstractDocumentationProvider {

    @Override
    public @Nullable @Nls String getQuickNavigateInfo(PsiElement element, PsiElement originalElement) {
        return hoverFor(element, originalElement)
                .map(hover -> hover.signature().isEmpty()
                        ? hover.title()
                        : hover.title() + " — " + hover.signature())
                .orElse(null);
    }

    @Override
    public @Nullable @Nls String generateDoc(PsiElement element, @Nullable PsiElement originalElement) {
        return hoverFor(element, originalElement).map(ExtendedGherkinDocumentationProvider::toHtml).orElse(null);
    }

    private static Optional<Hovers.Hover> hoverFor(PsiElement element, @Nullable PsiElement originalElement) {
        PsiElement target = originalElement != null ? originalElement : element;
        PsiFile file = target.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return Optional.empty();
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        return analysis.language().hover(analysis.tree(), target.getTextOffset());
    }

    private static @Nls String toHtml(@NotNull Hovers.Hover hover) {
        StringBuilder html = new StringBuilder();
        html.append(HtmlChunk.tag("b").addText(hover.title()));
        if (!hover.signature().isEmpty()) {
            html.append("<br/><code>").append(StringUtil.escapeXmlEntities(hover.signature())).append("</code>");
        }
        if (!hover.description().isEmpty()) {
            html.append("<p>").append(StringUtil.escapeXmlEntities(hover.description()).replace("\n", "<br/>")).append("</p>");
        }
        if (hover.deprecated()) {
            html.append("<p><b>Deprecated:</b> ")
                    .append(StringUtil.escapeXmlEntities(hover.deprecatedReason()))
                    .append("</p>");
        }
        return html.toString();
    }
}
