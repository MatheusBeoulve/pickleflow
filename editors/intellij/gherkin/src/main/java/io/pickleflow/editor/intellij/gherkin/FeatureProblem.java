package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.util.TextRange;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A problem of a feature file, as the annotator (syntax) or an inspection (the rest) reports it.
 *
 * @param problem  what the problem is; {@code null} for a DocString content type that only glue the feature cannot use
 *                 converts
 * @param offset   where it starts in the file
 * @param end      where it ends; the same as {@code offset} at a place rather than a range
 * @param message  what to tell
 * @param severity how bad it is
 * @param fixes    what fixes it, best first
 */
public record FeatureProblem(@Nullable Problem problem,
                             int offset,
                             int end,
                             @Nls @NotNull String message,
                             @NotNull Diagnostic.Severity severity,
                             @NotNull List<IntentionAction> fixes) {

    public FeatureProblem {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(severity, "severity");
        fixes = List.copyOf(fixes);
    }

    /**
     * @return whether its severity is its problem's usual one, so that the inspection profile may set it; otherwise the
     *         feature's own settings, such as strict tags, or broken glue decided it
     */
    public boolean hasUsualSeverity() {
        return problem != null && severity == problem.severity();
    }

    /**
     * @param textLength the length of the file's text
     * @return the range to mark in it: a place is marked as the character after it, or before it at the end
     */
    public @NotNull TextRange range(int textLength) {
        int start = Math.max(0, Math.min(offset, textLength));
        int stop = Math.max(start, Math.min(end, textLength));
        if (start < stop || textLength == 0) {
            return TextRange.create(start, stop);
        }
        return start == textLength ? TextRange.create(start - 1, start) : TextRange.create(start, start + 1);
    }
}
