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

import java.util.Objects;

/**
 * The documentation of what a feature file documents at an offset: its {@link FeatureDocSubject}, presented with its
 * icon and file, leading to its source (Jump to Source), with a one-line hint and its documentation.
 */
@SuppressWarnings("UnstableApiUsage") // DocumentationTarget/Pointer/TargetPresentation are the only platform doc APIs
final class FeatureDocTarget implements DocumentationTarget {

    private final FeatureDocContext context;
    private final FeatureDocSubject subject;
    private final int offset;

    private FeatureDocTarget(FeatureDocContext context, FeatureDocSubject subject, int offset) {
        this.context = context;
        this.subject = subject;
        this.offset = offset;
    }

    /** @return the documentation at {@code offset} of {@code file}, or {@code null} when nothing is documented there */
    static @Nullable FeatureDocTarget at(@NotNull PsiFile file, int offset) {
        if (!(file instanceof ExtendedGherkinFile) || !file.isValid() || offset < 0 || offset > file.getTextLength()) {
            return null;
        }
        FeatureDocContext context = FeatureDocContext.of(file);
        return FeatureDocSubject.at(context, offset)
                .map(subject -> new FeatureDocTarget(context, subject, offset))
                .orElse(null);
    }

    PsiFile file() {
        return context.file();
    }

    @Override
    public @NotNull Pointer<FeatureDocTarget> createPointer() {
        PsiFile file = context.file();
        SmartPsiFileRange range = SmartPointerManager.getInstance(file.getProject())
                .createSmartPsiFileRangePointer(file, subject.range());
        int delta = Math.max(0, offset - subject.range().getStartOffset());
        return pointer(range, delta);
    }

    private static Pointer<FeatureDocTarget> pointer(SmartPsiFileRange range, int delta) {
        return () -> {
            PsiFile current = range.getElement();
            Segment segment = range.getRange();
            if (current == null || !current.isValid() || segment == null) {
                return null;
            }
            int at = Math.min(segment.getStartOffset() + delta, segment.getEndOffset());
            return at(current, at);
        };
    }

    @Override
    public @NotNull TargetPresentation computePresentation() {
        PsiFile file = context.file();
        return TargetPresentation.builder(subject.title())
                .icon(subject.icon())
                .locationText(file.getName(), file.isValid() ? file.getIcon(0) : null)
                .presentation();
    }

    /** Jump to Source: where the subject's source is, as Java's documentation leads to the declaration documented. */
    @Override
    public @Nullable Navigatable getNavigatable() {
        return context.file().isValid() ? subject.source(context) : null;
    }

    @Override
    public @Nullable String computeDocumentationHint() {
        return context.file().isValid() ? StringUtil.escapeXmlEntities(subject.hint(context)) : null;
    }

    @Override
    public @Nullable DocumentationResult computeDocumentation() {
        return context.file().isValid() ? DocumentationResult.documentation(subject.html(context)) : null;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FeatureDocTarget that
                && context.file().equals(that.context.file())
                && subject.getClass().equals(that.subject.getClass())
                && subject.range().equals(that.subject.range())
                && subject.title().equals(that.subject.title());
    }

    @Override
    public int hashCode() {
        return Objects.hash(context.file(), subject.getClass(), subject.range(), subject.title());
    }
}
