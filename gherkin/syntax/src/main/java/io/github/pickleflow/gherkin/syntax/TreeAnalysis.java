package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One language's analyses of one tree, each computed on first use, kept with the tree ({@link SyntaxTree#analysis}).
 */
final class TreeAnalysis {

    volatile @Nullable List<Diagnostic> diagnostics;
    volatile @Nullable List<DocStringInjection> docStrings;
    volatile @Nullable List<OutlineParameter> parameters;
    volatile @Nullable List<Highlights.Highlight> highlights;
    volatile @Nullable List<QuickFixes.Fix> quickFixes;
    volatile @Nullable List<InlayHints.Hint> inlayHints;
    volatile @Nullable List<ProseRanges.Range> proseRanges;
    volatile @Nullable StepAnalysis steps;

    /**
     * Where a tree keeps its languages' analyses of it. The slot holds the analyses of the {@value #KEPT_ANALYSES} languages
     * that analyzed the tree most recently, so a tree analyzed by a few languages in turn, as an editor's tree is by its
     * glue's language and that of the glue out of its reach, does not analyze itself again on every switch, and a tree
     * that outlives languages, as an editor's tree of a file does while the glue around it changes, does not keep them all.
     */
    private static final Object ANALYSIS_SLOT = new Object();

    /** How many languages' analyses a tree keeps. */
    private static final int KEPT_ANALYSES = 4;

    /** An analysis, with the language it is of. */
    private record OwnedAnalysis(GherkinLanguage language, TreeAnalysis analysis) {}

    /** A tree's analysis slot: its latest languages' analyses, most recent first. */
    private static final class AnalysisSlot {
        private volatile List<OwnedAnalysis> recent = List.of();
    }

    @SuppressWarnings("ReferenceEquality") // an analysis is of one language instance
    static TreeAnalysis of(GherkinLanguage language, SyntaxTree tree) {
        AnalysisSlot slot = Objects.requireNonNull(tree, "tree").analysis(ANALYSIS_SLOT, AnalysisSlot::new);
        List<OwnedAnalysis> recent = slot.recent;
        for (OwnedAnalysis owned : recent) {
            if (owned.language() == language) {
                return owned.analysis();
            }
        }
        // two threads may both make one, or drop another's; any analysis is complete, as it fills itself in lazily
        OwnedAnalysis created = new OwnedAnalysis(language, new TreeAnalysis());
        List<OwnedAnalysis> next = new ArrayList<>(KEPT_ANALYSES);
        next.add(created);
        next.addAll(recent.subList(0, Math.min(recent.size(), KEPT_ANALYSES - 1)));
        slot.recent = List.copyOf(next);
        return created.analysis();
    }
}
