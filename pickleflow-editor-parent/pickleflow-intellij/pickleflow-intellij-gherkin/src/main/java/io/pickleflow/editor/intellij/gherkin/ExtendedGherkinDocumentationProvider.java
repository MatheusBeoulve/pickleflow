package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.impl.FakePsiElement;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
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

    /**
     * A step's text is one leaf, so the offset documentation asks at is the step's start: a value or an outline
     * parameter under the caret, which has documentation of its own, is pointed at here.
     */
    @Override
    public @Nullable PsiElement getCustomDocumentationElement(@NotNull Editor editor, @NotNull PsiFile file,
                                                              @Nullable PsiElement contextElement, int targetOffset) {
        if (!(file instanceof ExtendedGherkinFile) || contextElement == null) {
            return null;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        return analysis.language().hover(analysis.tree(), targetOffset)
                .filter(hover -> hover.kind() == Hovers.Kind.PARAMETER)
                .map(hover -> (PsiElement) new StepPart(contextElement, hover.offset(), hover.end()))
                .orElse(null);
    }

    /**
     * A part of a step's text, such as a value, from {@code offset} to {@code end} in its leaf's file. It is named
     * by that text, which the documentation popup shows as its title: an element with neither name nor text cannot be
     * presented there.
     */
    @SuppressWarnings("serial") // FakePsiElement is Serializable and wraps a live PSI leaf
    static final class StepPart extends FakePsiElement {

        private final PsiElement leaf;
        private final int offset;
        private final int end;

        StepPart(PsiElement leaf, int offset, int end) {
            this.leaf = leaf;
            this.offset = offset;
            this.end = end;
        }

        @Override
        public @NotNull String getName() {
            return getText();
        }

        @Override
        public @NotNull String getText() {
            PsiFile file = leaf.getContainingFile();
            String text = file == null ? "" : file.getText();
            return end <= text.length() ? text.substring(offset, end) : "";
        }

        @Override
        public PsiElement getParent() {
            return leaf;
        }

        @Override
        public int getTextOffset() {
            return offset;
        }

        @Override
        public boolean isValid() {
            return leaf.isValid();
        }
    }

    private static Optional<Hovers.Hover> hoverFor(PsiElement element, @Nullable PsiElement originalElement) {
        PsiElement target = element instanceof StepPart || originalElement == null ? element : originalElement;
        PsiFile file = target.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return Optional.empty();
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        int offset = target.getTextOffset();
        Optional<Hovers.Hover> hover = analysis.language().hover(analysis.tree(), offset);
        if (hover.isPresent() || analysis.language().matchedStepAt(analysis.tree(), offset).isPresent()) {
            return hover;
        }
        return analysis.unavailable().stepAt(analysis.tree(), offset)
                .map(match -> unavailableHover(match, offset));
    }

    /** Documents a step only a definition the feature cannot use matches: the definition, and why. */
    private static Hovers.Hover unavailableHover(UnavailableGlue.StepMatch match, int offset) {
        GherkinGlueUnavailability unavailability = match.unavailability();
        String why = unavailability.kind() == GherkinGlueUnavailability.Kind.OUT_OF_REACH
                ? "This definition does not reach this feature: "
                : "This definition cannot be used: ";
        String description = match.step().description().isEmpty()
                ? why + unavailability.reason()
                : match.step().description() + "\n\n" + why + unavailability.reason();
        return new Hovers.Hover(Hovers.Kind.STEP, match.step().pattern(), match.step().kind().name(), description, "",
                offset, offset);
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
