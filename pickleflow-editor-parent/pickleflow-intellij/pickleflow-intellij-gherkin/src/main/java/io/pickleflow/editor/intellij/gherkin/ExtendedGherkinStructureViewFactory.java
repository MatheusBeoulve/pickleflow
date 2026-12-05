package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.ide.projectView.PresentationData;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.StructureViewModelBase;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.lang.PsiStructureViewFactory;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.NodeKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;

/**
 * Populates IntelliJ's Structure tool window using {@link DocumentOutline#symbols}.
 */
public final class ExtendedGherkinStructureViewFactory implements PsiStructureViewFactory {

    @Override
    public @Nullable StructureViewBuilder getStructureViewBuilder(@NotNull PsiFile psiFile) {
        if (!(psiFile instanceof ExtendedGherkinFile)) {
            return null;
        }
        return new TreeBasedStructureViewBuilder() {
            @Override
            public @NotNull StructureViewModel createStructureViewModel(@Nullable Editor editor) {
                return new StructureViewModelBase(psiFile, editor, new FileTreeElement(psiFile));
            }
        };
    }

    private static final class FileTreeElement implements StructureViewTreeElement {

        private final PsiFile file;

        private FileTreeElement(PsiFile file) {
            this.file = file;
        }

        @Override
        public Object getValue() {
            return file;
        }

        @Override
        public @NotNull ItemPresentation getPresentation() {
            return new PresentationData(file.getName(), null, file.getIcon(0), null);
        }

        @Override
        public TreeElement @NotNull [] getChildren() {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            List<DocumentOutline.Symbol> symbols = DocumentOutline.symbols(analysis.tree());
            return toElements(file, symbols);
        }

        @Override
        public void navigate(boolean requestFocus) {
            file.navigate(requestFocus);
        }

        @Override
        public boolean canNavigate() {
            return file.canNavigate();
        }

        @Override
        public boolean canNavigateToSource() {
            return file.canNavigateToSource();
        }
    }

    private static final class SymbolTreeElement implements StructureViewTreeElement {

        private final PsiFile file;
        private final DocumentOutline.Symbol symbol;

        private SymbolTreeElement(PsiFile file, DocumentOutline.Symbol symbol) {
            this.file = file;
            this.symbol = symbol;
        }

        @Override
        public Object getValue() {
            return symbol;
        }

        @Override
        public @NotNull ItemPresentation getPresentation() {
            String label = symbol.kind() == NodeKind.TAG
                    ? symbol.keyword()
                    : (symbol.name().isEmpty() ? symbol.keyword() : symbol.keyword() + ": " + symbol.name());
            return new PresentationData(label, null, iconFor(symbol.kind()), null);
        }

        @Override
        public TreeElement @NotNull [] getChildren() {
            return toElements(file, symbol.children());
        }

        @Override
        public void navigate(boolean requestFocus) {
            VirtualFile vf = file.getVirtualFile();
            if (vf != null) {
                new OpenFileDescriptor(file.getProject(), vf, symbol.nameOffset()).navigate(requestFocus);
            }
        }

        @Override
        public boolean canNavigate() {
            return file.getVirtualFile() != null;
        }

        @Override
        public boolean canNavigateToSource() {
            return canNavigate();
        }

        private static Icon iconFor(NodeKind kind) {
            return switch (kind) {
                case FEATURE -> AllIcons.Nodes.Module;
                case RULE -> AllIcons.Nodes.Package;
                case BACKGROUND -> AllIcons.Nodes.ConfigFolder;
                case SCENARIO -> AllIcons.Nodes.Method;
                case EXAMPLES -> AllIcons.Nodes.DataTables;
                case TAG -> AllIcons.Nodes.Annotationtype;
                default -> AllIcons.Nodes.Tag;
            };
        }
    }

    private static TreeElement[] toElements(PsiFile file, List<DocumentOutline.Symbol> symbols) {
        if (symbols.isEmpty()) {
            return TreeElement.EMPTY_ARRAY;
        }
        List<TreeElement> elements = new ArrayList<>(symbols.size());
        for (DocumentOutline.Symbol symbol : symbols) {
            elements.add(new SymbolTreeElement(file, symbol));
        }
        return elements.toArray(TreeElement.EMPTY_ARRAY);
    }
}
