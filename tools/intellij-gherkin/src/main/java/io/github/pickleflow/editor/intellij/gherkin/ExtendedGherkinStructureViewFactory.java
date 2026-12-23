package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewModelBase;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.structureView.impl.common.PsiTreeElementBase;
import com.intellij.ide.util.treeView.smartTree.Sorter;
import com.intellij.lang.PsiStructureViewFactory;
import com.intellij.ide.util.PsiNavigationSupport;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.github.pickleflow.gherkin.syntax.DocumentOutline;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * The Structure tool window of a feature, as {@code DocumentOutline#symbols} outlines it: its Feature, Rules,
 * Backgrounds, Scenarios and Examples, with their tags. Each element is the PSI element of its syntax node, so the view
 * follows the caret, and a scenario shows the tags it inherits beside its name.
 */
public final class ExtendedGherkinStructureViewFactory implements PsiStructureViewFactory {

    /** The node kinds the outline shows. */
    private static final Set<NodeKind> OUTLINED = Set.of(
            NodeKind.FEATURE, NodeKind.RULE, NodeKind.BACKGROUND, NodeKind.SCENARIO, NodeKind.EXAMPLES, NodeKind.TAG);

    @Override
    public @Nullable StructureViewBuilder getStructureViewBuilder(PsiFile psiFile) {
        if (!(psiFile instanceof ExtendedGherkinFile file)) {
            return null;
        }
        return new TreeBasedStructureViewBuilder() {
            @Override
            public StructureViewModel createStructureViewModel(@Nullable Editor editor) {
                return new Model(file, editor);
            }
        };
    }

    private static final class Model extends StructureViewModelBase implements StructureViewModel.ElementInfoProvider {

        Model(ExtendedGherkinFile file, @Nullable Editor editor) {
            super(file, editor, new FileElement(file));
            withSuitableClasses(ExtendedGherkinElement.class);
            withSorters(Sorter.ALPHA_SORTER);
        }

        /** The caret's element is the innermost outlined node around it. */
        @Override
        protected boolean isSuitable(PsiElement element) {
            return super.isSuitable(element) && OUTLINED.contains(ExtendedGherkinPsi.kind(element));
        }

        @Override
        public boolean isAlwaysShowsPlus(StructureViewTreeElement element) {
            return false;
        }

        @Override
        public boolean isAlwaysLeaf(StructureViewTreeElement element) {
            return element instanceof SymbolElement symbol && symbol.symbol.kind() == NodeKind.TAG;
        }
    }

    private static final class FileElement extends PsiTreeElementBase<PsiFile> {

        FileElement(PsiFile file) {
            super(file);
        }

        @Override
        public Collection<StructureViewTreeElement> getChildrenBase() {
            PsiFile file = getElement();
            return file == null ? List.of() : elements(file, DocumentOutline.symbols(syntax(file)));
        }

        @Override
        public @Nullable String getPresentableText() {
            PsiFile file = getElement();
            return file != null ? file.getName() : null;
        }
    }

    /** An outlined node, whose value is its PSI element. */
    private static final class SymbolElement extends PsiTreeElementBase<PsiElement> {

        private final DocumentOutline.Symbol symbol;

        SymbolElement(PsiElement element, DocumentOutline.Symbol symbol) {
            super(element);
            this.symbol = symbol;
        }

        @Override
        public Collection<StructureViewTreeElement> getChildrenBase() {
            PsiElement element = getElement();
            return element == null ? List.of() : elements(element.getContainingFile(), symbol.children());
        }

        @Override
        public String getPresentableText() {
            if (symbol.kind() == NodeKind.TAG || symbol.name().isEmpty()) {
                return symbol.keyword();
            }
            return symbol.keyword() + ": " + symbol.name();
        }

        /** A scenario's inherited tags, beside its name; its own are its children. */
        @Override
        public @Nullable String getLocationString() {
            PsiElement element = getElement();
            if (symbol.kind() != NodeKind.SCENARIO || element == null) {
                return null;
            }
            String inherited = ScenarioTags.at(syntax(element.getContainingFile()), symbol.nameOffset())
                    .map(ScenarioTags::inheritedText)
                    .orElse("");
            return inherited.isEmpty() ? null : inherited;
        }

        @Override
        public Icon getIcon(boolean open) {
            return ExtendedGherkinIcons.of(symbol.kind());
        }

        @Override
        public void navigate(boolean requestFocus) {
            // to the name, rather than to the tags the node starts with
            PsiElement element = getElement();
            if (element == null) {
                return;
            }
            VirtualFile file = element.getContainingFile().getVirtualFile();
            if (file != null) {
                PsiNavigationSupport.getInstance()
                        .createNavigatable(element.getProject(), file, symbol.nameOffset())
                        .navigate(requestFocus);
            }
        }
    }

    private static SyntaxTree syntax(PsiFile file) {
        return ExtendedGherkinLanguageService.parseSyntaxOnly(file);
    }

    private static List<StructureViewTreeElement> elements(PsiFile file, List<DocumentOutline.Symbol> symbols) {
        List<StructureViewTreeElement> elements = new ArrayList<>(symbols.size());
        for (DocumentOutline.Symbol symbol : symbols) {
            PsiElement element = ExtendedGherkinPsi.element(file, symbol.kind(), symbol.offset());
            if (element != null) {
                elements.add(new SymbolElement(element, symbol));
            }
        }
        return elements;
    }
}
