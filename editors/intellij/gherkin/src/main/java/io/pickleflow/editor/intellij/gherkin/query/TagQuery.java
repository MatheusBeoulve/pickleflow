package io.pickleflow.editor.intellij.gherkin.query;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runs a tag query, such as {@code @smoke and not @wip}, over the project's feature files: which scenarios it
 * selects, and what is wrong with it, checked against the {@code @Meta} types of every feature's glue. A tag no
 * {@code @Meta} declares is reported as the project's {@link io.pickleflow.editor.intellij.gherkin.settings.TagPolicy}
 * reports its use in a file.
 */
public final class TagQuery {

    /**
     * A scenario the query selects.
     *
     * @param file   its feature file
     * @param target the scenario
     */
    public record Hit(@NotNull VirtualFile file, @NotNull DocumentOutline.RunTarget target) {

        public Hit {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(target, "target");
        }
    }

    /**
     * What a query found.
     *
     * @param query  the query
     * @param hits   the scenarios it selects, by file path and then in file order; none when it is invalid
     * @param issues what is wrong with it, errors first; a query with an error selects nothing
     */
    public record Result(@NotNull String query, @NotNull List<Hit> hits, @NotNull List<QueryAnalysis.Issue> issues) {

        public Result {
            Objects.requireNonNull(query, "query");
            hits = List.copyOf(hits);
            issues = List.copyOf(issues);
        }
    }

    private TagQuery() {}

    /**
     * Requires a read action and smart mode; checks for cancellation between files.
     *
     * @param project the project
     * @param query   the query; a blank one selects every scenario
     * @return what it found
     */
    public static @NotNull Result run(@NotNull Project project, @NotNull String query) {
        List<VirtualFile> files = new ArrayList<>(project.getService(GherkinFeatureUsages.class)
                .featureFiles(GlobalSearchScope.projectScope(project)));
        files.sort(Comparator.comparing(VirtualFile::getPath));
        PsiManager psiManager = PsiManager.getInstance(project);
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(project);
        List<ExtendedGherkinLanguageService.ResolvedAnalysis> analyses = new ArrayList<>(files.size());
        List<VirtualFile> analyzed = new ArrayList<>(files.size());
        for (VirtualFile file : files) {
            ProgressManager.checkCanceled();
            PsiFile psiFile = psiManager.findFile(file);
            if (psiFile instanceof ExtendedGherkinFile) {
                analyses.add(service.analyze(psiFile));
                analyzed.add(file);
            }
        }

        List<QueryAnalysis.Issue> issues = new ArrayList<>(QueryAnalysis.validate(query, tagTypes(analyses),
                service.tagPolicy().unknownQueryTags()));
        issues.sort(Comparator.comparing(QueryAnalysis.Issue::severity));
        if (issues.stream().anyMatch(issue -> issue.severity() == Diagnostic.Severity.ERROR)) {
            return new Result(query, List.of(), issues);
        }
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < analyzed.size(); i++) {
            ProgressManager.checkCanceled();
            for (DocumentOutline.RunTarget target : QueryAnalysis.matchingScenarios(analyses.get(i).tree(), query)) {
                hits.add(new Hit(analyzed.get(i), target));
            }
        }
        return new Result(query, hits, issues);
    }

    /** Every {@code @Meta} type some feature's glue declares, each once. */
    private static List<TagType> tagTypes(List<ExtendedGherkinLanguageService.ResolvedAnalysis> analyses) {
        Map<String, TagType> byId = new LinkedHashMap<>();
        for (ExtendedGherkinLanguageService.ResolvedAnalysis analysis : analyses) {
            for (TagType type : analysis.language().tagTypes()) {
                byId.putIfAbsent(type.id(), type);
            }
        }
        return List.copyOf(byId.values());
    }
}
