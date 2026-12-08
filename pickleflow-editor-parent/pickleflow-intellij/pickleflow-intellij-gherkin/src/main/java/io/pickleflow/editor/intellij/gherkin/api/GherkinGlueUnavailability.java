package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.codeInsight.intention.IntentionAction;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

/**
 * Why glue that exists cannot be used from a feature, as the host-language plugin words it, and what would fix it.
 * The Gherkin plugin shows it and offers the fixes; what makes glue unavailable, such as a visibility rule, is the
 * host's knowledge.
 *
 * @param kind   whether the glue is not meant for the feature, or meant for it but unusable
 * @param reason why, for a person to read, such as {@code it is PACKAGE glue in package shop, which reaches only ...}
 * @param fixes  edits to the host's sources that would make the glue available, possibly none
 */
public record GherkinGlueUnavailability(@NotNull Kind kind,
                                        @NotNull String reason,
                                        @NotNull List<IntentionAction> fixes) {

    /** How glue is unavailable. */
    public enum Kind {
        /** The glue is valid, but not meant for this feature: it does not reach it. */
        OUT_OF_REACH,
        /** The glue reaches the feature, but cannot be used: its own definition is wrong, so it does not build. */
        BROKEN
    }

    public GherkinGlueUnavailability {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(reason, "reason");
        fixes = List.copyOf(fixes);
    }
}
