package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.ResolveResult;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinCellElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinReferenceLeaf;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The references of a scenario outline beyond its steps': a {@code <column>} in its name to its Examples column, and a
 * value of its Examples to the parameter types its column's {@code <column>}s are read with. A column is declared by
 * its Examples header cell; renaming it renames its {@code <column>}s, their brackets kept.
 */
final class OutlineReferences {

    private OutlineReferences() {}

    /**
     * A scenario's name refers by its {@code <column>}s to its Examples columns; a value of an Examples table to the
     * parameter types its column's {@code <column>}s are read with, as the outline's steps read them.
     */
    static final class LeafReferenceProvider extends PsiReferenceProvider {

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            if (!(element instanceof ExtendedGherkinReferenceLeaf leaf)
                    || !(leaf.getContainingFile() instanceof ExtendedGherkinFile)) {
                return PsiReference.EMPTY_ARRAY;
            }
            List<PsiReference> refs = new ArrayList<>();
            if (leaf instanceof ExtendedGherkinCellElement cell) {
                ExtendedGherkinColumnElement header = cell.columnHeader();
                if (header != null && !cell.getText().isBlank()) {
                    GherkinReferences.addIfResolved(refs, new ExamplesValueReference(cell, header.getName()));
                }
                return refs.toArray(PsiReference.EMPTY_ARRAY);
            }
            int start = leaf.getTextRange().getStartOffset();
            int end = leaf.getTextRange().getEndOffset();
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(leaf);
            for (OutlineParameter parameter : analysis.language().parameters(analysis.tree())) {
                if (parameter.offset() >= start && parameter.end() <= end) {
                    refs.add(new OutlineColumnReference(leaf, TextRange.create(parameter.offset() - start,
                            parameter.end() - start), parameter.offset(), parameter.name()));
                }
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /**
     * A value of an Examples table, referring to the parameter types it is read with: those of the outline's steps
     * whose value is its column's {@code <column>} alone.
     */
    static final class ExamplesValueReference extends PsiReferenceBase.Poly<ExtendedGherkinCellElement> {

        private final String column;

        private ExamplesValueReference(ExtendedGherkinCellElement cell, String column) {
            super(cell, TextRange.from(0, cell.getTextLength()), true);
            this.column = column;
        }

        @Override
        public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(myElement);
            SyntaxTree tree = analysis.tree();
            SyntaxNode outline = null;
            for (SyntaxNode node : tree.nodesAt(myElement.getTextRange().getStartOffset())) {
                if (node.kind() == NodeKind.SCENARIO) {
                    outline = node;
                }
            }
            if (outline == null) {
                return ResolveResult.EMPTY_ARRAY;
            }
            String written = "<" + column + ">";
            Set<PsiElement> targets = new LinkedHashSet<>();
            for (SyntaxNode step : outline.nodes(NodeKind.STEP)) {
                Optional<StepMatcher.Match> match = analysis.language().matchedStepAt(tree, step.offset());
                if (match.isEmpty()) {
                    continue;
                }
                for (GherkinReferences.StepValue value : GherkinReferences.values(analysis, match.get())) {
                    if (tree.text().substring(value.offset(), value.end()).equals(written)) {
                        PsiElement target = analysis.glue().parameterTypeResolver()
                                .apply(match.get().stepType().id(), value.placeholder());
                        if (target != null) {
                            targets.add(target);
                        }
                    }
                }
            }
            return PsiElementResolveResult.createResults(targets);
        }

        /** The value is no name of its parameter type. */
        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            return myElement;
        }

        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            return myElement;
        }
    }

    /**
     * A {@code <column>} outline parameter, in a step or a scenario's name, referring to the Examples header cell
     * declaring its column. Renaming the column renames it, its brackets kept.
     */
    static final class OutlineColumnReference extends PsiReferenceBase<PsiElement> {

        private final int documentOffset;
        private final String columnName;

        OutlineColumnReference(PsiElement element,
                                       TextRange rangeInElement,
                                       int documentOffset,
                                       String columnName) {
            super(element, rangeInElement, true);
            this.documentOffset = documentOffset;
            this.columnName = columnName;
        }

        @Override
        public @Nullable PsiElement resolve() {
            List<ExtendedGherkinColumnElement> columns = columns(myElement, documentOffset, columnName);
            return columns.isEmpty() ? null : columns.get(0);
        }

        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            return super.handleElementRename("<" + newElementName + ">");
        }

        @Override
        public boolean isReferenceTo(@NotNull PsiElement element) {
            // a column is declared by each of its outline's Examples headers naming it, as a rename from any shows
            return element instanceof ExtendedGherkinColumnElement column && columnName.equals(column.getName())
                    && element.getManager().areElementsEquivalent(element.getContainingFile(),
                            myElement.getContainingFile())
                    && columns(myElement, documentOffset, columnName).contains(column);
        }
    }

    /**
     * @return the header cells, in every Examples table of the outline around {@code offset} in {@code element}'s file,
     *         declaring the column {@code name}, in text order
     */
    static List<ExtendedGherkinColumnElement> columns(PsiElement element, int offset, String name) {
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(element);
        Optional<SyntaxNode> outline = ScenarioOutlines.at(analysis.tree(), offset);
        if (outline.isEmpty()) {
            return List.of();
        }
        List<ExtendedGherkinColumnElement> columns = new ArrayList<>();
        for (ScenarioOutlines.Column column : ScenarioOutlines.columns(analysis.tree(), outline.get(), name)) {
            if (element.getContainingFile().findElementAt(column.offset()) instanceof ExtendedGherkinColumnElement cell) {
                columns.add(cell);
            }
        }
        return columns;
    }

    /** @return the header cells declaring {@code column}'s column in its outline, {@code column} among them */
    static List<ExtendedGherkinColumnElement> columns(ExtendedGherkinColumnElement column) {
        return columns(column, column.getTextRange().getStartOffset(), column.getName());
    }
}
