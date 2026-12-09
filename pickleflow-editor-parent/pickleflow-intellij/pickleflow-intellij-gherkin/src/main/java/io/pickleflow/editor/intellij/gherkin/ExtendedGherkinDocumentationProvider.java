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
 * directives directly from {@link Hovers}; and, on a scenario's header, the scenario as {@link ScenarioDocumentation}
 * describes it: where it is, its description, steps, examples and tags.
 */
public final class ExtendedGherkinDocumentationProvider extends AbstractDocumentationProvider {

    /** One line, as HTML: what a step's pattern or a tag's text holds, such as {@code <count>}, is escaped. */
    @Override
    public @Nullable @Nls String getQuickNavigateInfo(PsiElement element, PsiElement originalElement) {
        Optional<Hovers.Hover> hover = hoverFor(element, originalElement);
        if (hover.isPresent()) {
            return StringUtil.escapeXmlEntities(hover.get().signature().isEmpty()
                    ? hover.get().title()
                    : hover.get().title() + " — " + hover.get().signature());
        }
        return scenarioTagsFor(element, originalElement)
                .map(tags -> StringUtil.escapeXmlEntities(tags.inherited().isEmpty()
                        ? tags.name()
                        : ExtendedGherkinBundle.message("doc.quick.inherits", tags.name(), tags.inheritedText())))
                .orElse(null);
    }

    @Override
    public @Nullable @Nls String generateDoc(PsiElement element, @Nullable PsiElement originalElement) {
        Optional<Hovers.Hover> hover = hoverFor(element, originalElement);
        if (hover.isPresent()) {
            return toHtml(hover.get());
        }
        return scenarioDocFor(element, originalElement);
    }

    /** The documentation of the scenario whose header {@code element} is on, or {@code null}. */
    private static @Nullable @Nls String scenarioDocFor(PsiElement element, @Nullable PsiElement originalElement) {
        PsiElement target = element instanceof TextPart || originalElement == null ? element : originalElement;
        PsiFile file = target.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        return ScenarioTags.at(analysis.tree(), target.getTextOffset())
                .map(tags -> ScenarioDocumentation.html(analysis.language(), analysis.tree(), tags))
                .orElse(null);
    }

    /** The tags of the scenario whose header {@code element} is on, its own and those it inherits. */
    private static Optional<ScenarioTags> scenarioTagsFor(PsiElement element, @Nullable PsiElement originalElement) {
        PsiElement target = element instanceof TextPart || originalElement == null ? element : originalElement;
        PsiFile file = target.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return Optional.empty();
        }
        return ScenarioTags.at(ExtendedGherkinLanguageService.parseSyntaxOnly(file), target.getTextOffset());
    }

    /**
     * A step's text is one leaf, so the offset documentation asks at is the step's start: a value or an outline
     * parameter under the caret, which has documentation of its own, is pointed at here; and so is a scenario's header,
     * where its tags are documented.
     */
    @Override
    public @Nullable PsiElement getCustomDocumentationElement(@NotNull Editor editor, @NotNull PsiFile file,
                                                              @Nullable PsiElement contextElement, int targetOffset) {
        if (!(file instanceof ExtendedGherkinFile) || contextElement == null) {
            return null;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        Optional<PsiElement> value = analysis.language().hover(analysis.tree(), targetOffset)
                .filter(hover -> hover.kind() == Hovers.Kind.PARAMETER)
                .map(hover -> new TextPart(contextElement, hover.offset(), hover.end()));
        if (value.isPresent()) {
            return value.get();
        }
        // a scenario's header refers to nothing, so the IDE finds nothing to document there unless pointed at it
        return ScenarioTags.at(analysis.tree(), targetOffset)
                .map(tags -> (PsiElement) new TextPart(contextElement, tags.headerOffset(), tags.headerEnd()))
                .orElse(null);
    }

    /**
     * A part of a line, such as a step's value or a scenario's header, from {@code offset} to {@code end} in its leaf's
     * file. It is named
     * by that text, which the documentation popup shows as its title: an element with neither name nor text cannot be
     * presented there.
     */
    @SuppressWarnings("serial") // FakePsiElement is Serializable and wraps a live PSI leaf
    static final class TextPart extends FakePsiElement {

        private final PsiElement leaf;
        private final int offset;
        private final int end;

        TextPart(PsiElement leaf, int offset, int end) {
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
        PsiElement target = element instanceof TextPart || originalElement == null ? element : originalElement;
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
                ? ExtendedGherkinBundle.message("doc.definition.out.of.reach", unavailability.reason())
                : ExtendedGherkinBundle.message("doc.definition.broken", unavailability.reason());
        String description = match.step().description().isEmpty()
                ? why
                : match.step().description() + "\n\n" + why;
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
            html.append("<p><b>").append(ExtendedGherkinBundle.message("doc.deprecated")).append("</b> ")
                    .append(StringUtil.escapeXmlEntities(hover.deprecatedReason()))
                    .append("</p>");
        }
        return html.toString();
    }
}
