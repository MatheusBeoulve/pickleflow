package io.pickleflow.editor.intellij.gherkin;

import com.intellij.model.Pointer;
import com.intellij.openapi.util.Segment;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.platform.backend.documentation.DocumentationResult;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiFileRange;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The documentation of what a feature file documents at an offset: its {@link FeatureDocSubject}, presented with its
 * icon and file, leading to its source (Jump to Source), with a one-line hint and its documentation.
 */
final class FeatureDocTarget implements DocumentationTarget {

    private final PsiFile file;
    private final FeatureDocSubject subject;

    private FeatureDocTarget(PsiFile file, FeatureDocSubject subject) {
        this.file = file;
        this.subject = subject;
    }

    /** @return the documentation at {@code offset} of {@code file}, or {@code null} when nothing is documented there */
    static @Nullable FeatureDocTarget at(@NotNull PsiFile file, int offset) {
        if (!(file instanceof ExtendedGherkinFile) || offset < 0 || offset > file.getTextLength()) {
            return null;
        }
        return FeatureDocSubject.at(FeatureDocContext.of(file), offset)
                .map(subject -> new FeatureDocTarget(file, subject))
                .orElse(null);
    }

    PsiFile file() {
        return file;
    }

    @Override
    public @NotNull Pointer<FeatureDocTarget> createPointer() {
        SmartPsiFileRange range = SmartPointerManager.getInstance(file.getProject())
                .createSmartPsiFileRangePointer(file, subject.range());
        return () -> {
            PsiFile current = range.getElement();
            Segment segment = range.getRange();
            return current == null || segment == null ? null : at(current, segment.getStartOffset());
        };
    }

    @Override
    public @NotNull TargetPresentation computePresentation() {
        return TargetPresentation.builder(subject.title())
                .icon(subject.icon())
                .locationText(file.getName(), file.getIcon(0))
                .presentation();
    }

    /** Jump to Source: where the subject's source is, as Java's documentation leads to the declaration documented. */
    @Override
    public @Nullable Navigatable getNavigatable() {
        return subject.source(FeatureDocContext.of(file));
    }

    @Override
    public @Nullable String computeDocumentationHint() {
        return StringUtil.escapeXmlEntities(subject.hint(FeatureDocContext.of(file)));
    }

    @Override
    public @NotNull DocumentationResult computeDocumentation() {
        return DocumentationResult.documentation(subject.html(FeatureDocContext.of(file)));
    }
}
