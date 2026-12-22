package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiSearchHelper;
import com.intellij.psi.search.UsageSearchContext;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.Processor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUse;
import io.pickleflow.editor.intellij.gherkin.api.GherkinWrapped;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinCellElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinReferenceLeaf;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * {@link GherkinFeatureUsages} over the project's {@code .feature} files: each file's references are resolved once,
 * and kept with the file's analysis ({@code ExtendedGherkinLanguageService#analyze}), so finding the usages of one
 * declaration after another resolves nothing again until a feature or the glue changes.
 */
public final class ExtendedGherkinFeatureUsages implements GherkinFeatureUsages {

    /** A reference of a feature file, and what it resolves to. */
    private record Usage(PsiReference reference, PsiElement target) {}

    private final Project project;

    public ExtendedGherkinFeatureUsages(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @NotNull Collection<VirtualFile> featureFiles(@NotNull GlobalSearchScope scope) {
        return FileTypeIndex.getFiles(ExtendedGherkinFileType.INSTANCE,
                scope.intersectWith(GlobalSearchScope.projectScope(project)));
    }

    @Override
    public boolean processReferences(@NotNull PsiElement target,
                                     @NotNull GlobalSearchScope scope,
                                     @NotNull Collection<String> words,
                                     @NotNull Processor<? super PsiReference> processor) {
        PsiManager psiManager = PsiManager.getInstance(project);
        return eachFeature(target, () -> candidates(scope, words), feature -> {
            for (Usage usage : usages(feature)) {
                if (psiManager.areElementsEquivalent(usage.target(), target) && !processor.process(usage.reference())) {
                    return false;
                }
            }
            return true;
        });
    }

    @Override
    public boolean processUses(@NotNull PsiElement target,
                               @NotNull GlobalSearchScope scope,
                               @NotNull Collection<String> words,
                               @NotNull Processor<? super GherkinUse> processor) {
        // an element is one use, however many of its references lead to the target
        Set<PsiElement> used = new HashSet<>();
        return processReferences(target, scope, words, reference -> {
            PsiElement element = reference.getElement();
            GherkinUse.Part part = partOf(element);
            return part == null || !used.add(element) || processor.process(new GherkinUse(element, part));
        });
    }

    /** @return which part of a feature {@code element} is, of those referring to glue; {@code null} for none */
    private static GherkinUse.@Nullable Part partOf(PsiElement element) {
        if (element instanceof ExtendedGherkinStepElement) {
            return GherkinUse.Part.STEP;
        }
        if (element instanceof ExtendedGherkinTagElement) {
            return GherkinUse.Part.TAG;
        }
        return element instanceof ExtendedGherkinCellElement ? GherkinUse.Part.EXAMPLES_VALUE : null;
    }

    @Override
    public @NotNull ModificationTracker modificationTracker() {
        // a feature's own edits, its creation and deletion, and the changes of files whose tree is not loaded, which
        // count for every language; then what every analysis reads besides its file
        ModificationTracker features = PsiModificationTracker.getInstance(project)
                .forLanguage(ExtendedGherkinLanguage.INSTANCE);
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(project);
        return () -> {
            long count = features.getModificationCount();
            for (ModificationTracker input : service.analysisInputs()) {
                count += input.getModificationCount();
            }
            return count;
        };
    }

    @Override
    public boolean processWrapped(@NotNull PsiElement hook,
                                  @NotNull GlobalSearchScope scope,
                                  @NotNull Processor<? super GherkinWrapped> processor) {
        PsiManager psiManager = PsiManager.getInstance(project);
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(project);
        return eachFeature(hook, () -> featureFiles(scope), feature -> {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = service.analyze(feature);
            for (GherkinHook declared : analysis.glue().hooks()) {
                if (!psiManager.areElementsEquivalent(analysis.glue().hookResolver().apply(declared.id()), hook)) {
                    continue;
                }
                for (SyntaxNode node : analysis.hooks().wrapped(declared)) {
                    PsiElement element = ExtendedGherkinPsi.element(feature, node.kind(), node.offset());
                    if (element != null && !processor.process(new GherkinWrapped(element, declared.wraps()))) {
                        return false;
                    }
                }
            }
            return true;
        });
    }

    @Override
    public boolean processConfigured(@NotNull PsiElement configurer,
                                     @NotNull GlobalSearchScope scope,
                                     @NotNull Processor<? super GherkinWrapped> processor) {
        PsiManager psiManager = PsiManager.getInstance(project);
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(project);
        return eachFeature(configurer, () -> featureFiles(scope), feature -> {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = service.analyze(feature);
            // a class bound by several tags, or several times, configures a node it selects once
            Set<SyntaxNode> nodes = new TreeSet<>(Comparator.comparingInt(SyntaxNode::offset));
            for (GherkinConfigurer declared : analysis.glue().configurers()) {
                if (psiManager.areElementsEquivalent(
                        analysis.glue().configurerResolver().apply(declared.id()), configurer)) {
                    nodes.addAll(analysis.hooks().configured(declared));
                }
            }
            for (SyntaxNode node : nodes) {
                PsiElement element = ExtendedGherkinPsi.element(feature, node.kind(), node.offset());
                GherkinHook.Wraps kind = switch (node.kind()) {
                    case FEATURE -> GherkinHook.Wraps.FEATURE;
                    case RULE -> GherkinHook.Wraps.RULE;
                    default -> GherkinHook.Wraps.SCENARIO;
                };
                if (element != null && !processor.process(new GherkinWrapped(element, kind))) {
                    return false;
                }
            }
            return true;
        });
    }

    /**
     * Passes each feature file {@code files} lists to {@code visit}, one read action each, so that a search does not
     * keep the IDE from writing meanwhile, while {@code about} is valid.
     *
     * @param visit returns {@code false} to stop
     * @return {@code false} if {@code visit} stopped, {@code true} otherwise
     */
    private boolean eachFeature(PsiElement about, Supplier<Collection<VirtualFile>> files,
                                Predicate<ExtendedGherkinFile> visit) {
        PsiManager psiManager = PsiManager.getInstance(project);
        for (VirtualFile file : ReadAction.compute(files::get)) {
            ProgressManager.checkCanceled();
            Boolean proceed = ReadAction.compute(() -> {
                if (!about.isValid()) {
                    return null;
                }
                return !(psiManager.findFile(file) instanceof ExtendedGherkinFile feature) || visit.test(feature);
            });
            if (proceed == null) {
                return true;
            }
            if (!proceed) {
                return false;
            }
        }
        return true;
    }

    /** The feature files of {@code scope} holding one of {@code words}, or all of them when there are none. */
    private Collection<VirtualFile> candidates(GlobalSearchScope scope, Collection<String> words) {
        Collection<VirtualFile> files = featureFiles(scope);
        if (words.isEmpty() || files.isEmpty()) {
            return files;
        }
        Set<VirtualFile> holding = new HashSet<>();
        PsiSearchHelper search = PsiSearchHelper.getInstance(project);
        GlobalSearchScope features = GlobalSearchScope.filesScope(project, files);
        for (String word : words) {
            search.processCandidateFilesForText(features, UsageSearchContext.ANY, false, word, file -> {
                holding.add(file);
                return true;
            });
        }
        return files.stream().filter(holding::contains).toList();
    }

    /** Every reference of {@code file} that resolves, with what it resolves to; kept as long as its analysis is. */
    private List<Usage> usages(PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> CachedValueProvider.Result.create(
                resolve(file),
                ExtendedGherkinLanguageService.getInstance(project).analysisDependencies(file)));
    }

    private static List<Usage> resolve(PsiFile file) {
        List<Usage> usages = new ArrayList<>();
        for (PsiElement element : PsiTreeUtil.findChildrenOfAnyType(file,
                ExtendedGherkinStepElement.class, ExtendedGherkinTagElement.class,
                ExtendedGherkinReferenceLeaf.class)) {
            for (PsiReference reference : element.getReferences()) {
                if (reference instanceof PsiPolyVariantReference poly) {
                    for (ResolveResult result : poly.multiResolve(false)) {
                        if (result.getElement() != null) {
                            usages.add(new Usage(reference, result.getElement()));
                        }
                    }
                } else {
                    PsiElement target = reference.resolve();
                    if (target != null) {
                        usages.add(new Usage(reference, target));
                    }
                }
            }
        }
        return List.copyOf(usages);
    }
}
