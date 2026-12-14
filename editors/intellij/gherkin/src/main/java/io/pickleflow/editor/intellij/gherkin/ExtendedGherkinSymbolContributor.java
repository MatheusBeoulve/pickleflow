package io.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.util.PsiNavigationSupport;
import com.intellij.navigation.ChooseByNameContributorEx;
import com.intellij.navigation.ItemPresentation;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.Processor;
import com.intellij.util.indexing.FindSymbolParameters;
import com.intellij.util.indexing.IdFilter;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.NodeKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Go to Symbol, and the Symbols tab of Search Everywhere, for feature files: their Features, Rules, Scenarios and
 * named Examples by name, and their tags, each occurrence on its own. An item reads where it is, such as
 * {@code Checkout › Pay by card · checkout.feature}, a tag naming what it tags, and opens at its name.
 *
 * <p>The symbols are those {@code DocumentOutline#symbols} outlines, read from the syntax tree each feature file keeps
 * until it changes; a search reads every feature file in its scope.</p>
 */
public final class ExtendedGherkinSymbolContributor implements ChooseByNameContributorEx {

    /** The node kinds that are symbols; a Background is left out, as it is seldom named. */
    private static final Set<NodeKind> SYMBOLS = Set.of(
            NodeKind.FEATURE, NodeKind.RULE, NodeKind.SCENARIO, NodeKind.EXAMPLES, NodeKind.TAG);

    @Override
    public void processNames(@NotNull Processor<? super String> processor,
                             @NotNull GlobalSearchScope scope,
                             @Nullable IdFilter filter) {
        Project project = scope.getProject();
        if (project == null) {
            return;
        }
        for (VirtualFile file : FileTypeIndex.getFiles(ExtendedGherkinFileType.INSTANCE, scope)) {
            for (Symbol symbol : symbols(project, file)) {
                if (!processor.process(symbol.name())) {
                    return;
                }
            }
        }
    }

    @Override
    public void processElementsWithName(@NotNull String name,
                                        @NotNull Processor<? super NavigationItem> processor,
                                        @NotNull FindSymbolParameters parameters) {
        Project project = parameters.getProject();
        for (VirtualFile file : FileTypeIndex.getFiles(ExtendedGherkinFileType.INSTANCE,
                parameters.getSearchScope())) {
            for (Symbol symbol : symbols(project, file)) {
                if (symbol.name().equals(name) && !processor.process(symbol)) {
                    return;
                }
            }
        }
    }

    private static List<Symbol> symbols(Project project, VirtualFile file) {
        ProgressManager.checkCanceled();
        PsiFile psiFile = PsiManager.getInstance(project).findFile(file);
        if (!(psiFile instanceof ExtendedGherkinFile)) {
            return List.of();
        }
        List<Symbol> symbols = new ArrayList<>();
        collect(project, file,
                DocumentOutline.symbols(ExtendedGherkinLanguageService.parseSyntaxOnly(psiFile)), List.of(), symbols);
        return symbols;
    }

    /** Adds {@code outlined}, and what they hold, to {@code symbols}; {@code path} names what holds them. */
    private static void collect(Project project,
                                VirtualFile file,
                                List<DocumentOutline.Symbol> outlined,
                                List<String> path,
                                List<Symbol> symbols) {
        for (DocumentOutline.Symbol node : outlined) {
            if (SYMBOLS.contains(node.kind()) && !node.name().isBlank()) {
                symbols.add(new Symbol(project, file, node.kind(), node.name().strip(), node.nameOffset(), path));
            }
            List<String> inner = path;
            if (node.kind() != NodeKind.TAG && !node.name().isBlank()) {
                inner = new ArrayList<>(path);
                inner.add(node.name().strip());
            }
            collect(project, file, node.children(), inner, symbols);
        }
    }

    /**
     * A symbol of a feature file.
     *
     * @param project    the project
     * @param file       the feature file
     * @param kind       what it is
     * @param name       its name, or a tag's text
     * @param nameOffset where its name starts, where it opens
     * @param path       the names of what holds it, outermost first
     */
    private record Symbol(Project project, VirtualFile file, NodeKind kind, String name, int nameOffset,
                          List<String> path) implements NavigationItem, ItemPresentation {

        @Override
        public @NotNull String getName() {
            return name;
        }

        @Override
        public @NotNull ItemPresentation getPresentation() {
            return this;
        }

        @Override
        public @NotNull String getPresentableText() {
            return name;
        }

        @Override
        public @NotNull String getLocationString() {
            return path.isEmpty() ? file.getName() : String.join(" › ", path) + " · " + file.getName();
        }

        @Override
        public @NotNull Icon getIcon(boolean unused) {
            return ExtendedGherkinIcons.of(kind);
        }

        @Override
        public void navigate(boolean requestFocus) {
            PsiNavigationSupport.getInstance().createNavigatable(project, file, nameOffset).navigate(requestFocus);
        }

        @Override
        public boolean canNavigate() {
            return file.isValid();
        }

        @Override
        public boolean canNavigateToSource() {
            return canNavigate();
        }
    }
}
