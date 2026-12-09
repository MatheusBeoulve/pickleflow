package io.pickleflow.editor.intellij.java;

import com.intellij.lang.java.JavaLanguage;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaDirectoryService;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Contributes live IntelliJ Java PSI glue ({@code @Meta} tags, {@code @Step}s, {@code @ParameterType}s,
 * {@code @DataTableType}s, and {@code @DocStringType}s) to Extended Gherkin, cached per module and per feature package
 * (for {@code @Glue(visibility = PACKAGE)}) until Java code, the project's roots, or indexing change. Editing a
 * feature file never rescans the glue.
 */
public final class JavaPsiGlueContributor implements GherkinGlueContributor {

    @Override
    public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
        if (DumbService.isDumb(project)) {
            return GherkinGlueSnapshot.EMPTY;
        }
        PsiFile original = file.getOriginalFile();
        Module module = ModuleUtilCore.findModuleForFile(original);
        String featurePackage = resolveFeaturePackage(project, original);
        ScopeCache cache;
        if (module != null) {
            cache = CachedValuesManager.getManager(project).getCachedValue(module, () ->
                    CachedValueProvider.Result.create(
                            new ScopeCache(project,
                                    GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true), module),
                            glueTracker(project)));
        } else {
            cache = CachedValuesManager.getManager(project).getCachedValue(project, () ->
                    CachedValueProvider.Result.create(
                            new ScopeCache(project, GlobalSearchScope.allScope(project), null),
                            glueTracker(project)));
        }
        return cache.forPackage(featurePackage);
    }

    /**
     * Changes with Java PSI, the project's roots (dependencies), and entering or leaving indexing, during which no
     * glue is contributed.
     */
    @Override
    public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
        return glueTracker(project);
    }

    // Static, so the cached-value providers above capture no contributor instance.
    static ModificationTracker glueTracker(Project project) {
        ModificationTracker java = PsiModificationTracker.getInstance(project).forLanguage(JavaLanguage.INSTANCE);
        ModificationTracker roots = ProjectRootManager.getInstance(project);
        ModificationTracker indexing = DumbService.getInstance(project).getModificationTracker();
        return () -> java.getModificationCount() + roots.getModificationCount() + indexing.getModificationCount();
    }

    static @Nullable String resolveFeaturePackage(@NotNull Project project, @NotNull PsiFile original) {
        PsiDirectory dir = original.getContainingDirectory();
        if (dir != null) {
            PsiPackage pkg = JavaDirectoryService.getInstance().getPackage(dir);
            if (pkg != null && !pkg.getQualifiedName().isEmpty()) {
                return pkg.getQualifiedName();
            }
            String byDir = PackageIndex.getInstance(project).getPackageNameByDirectory(dir.getVirtualFile());
            if (byDir != null && !byDir.isEmpty()) {
                return byDir;
            }
        }
        VirtualFile vfile = original.getVirtualFile();
        if (vfile != null && vfile.getParent() != null) {
            String byDir = PackageIndex.getInstance(project).getPackageNameByDirectory(vfile.getParent());
            if (byDir != null && !byDir.isEmpty()) {
                return byDir;
            }
            VirtualFile sourceRoot = ProjectFileIndex.getInstance(project).getSourceRootForFile(vfile);
            if (sourceRoot != null && !sourceRoot.equals(vfile.getParent())) {
                String rel = VfsUtilCore.getRelativePath(vfile.getParent(), sourceRoot, '/');
                if (rel != null && !rel.isEmpty()) {
                    return toJavaPackage(rel);
                }
            }
        }
        return "";
    }

    private static String toJavaPackage(String relativeDir) {
        StringBuilder out = new StringBuilder();
        for (String segment : relativeDir.split("/", -1)) {
            if (segment.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append('.');
            }
            for (int i = 0; i < segment.length(); i++) {
                char c = segment.charAt(i);
                if (i == 0 && !Character.isJavaIdentifierStart(c)) {
                    out.append('_');
                }
                out.append(Character.isJavaIdentifierPart(c) ? c : '_');
            }
        }
        return out.toString();
    }

    private static final class ScopeCache {
        private static final String NULL_PACKAGE_KEY = "<none>";

        private final Project project;
        private final GlobalSearchScope scope;
        private final @Nullable Module module;
        private final JavaPsiMetaTagReader.Result tags;
        private final Map<String, SmartPsiElementPointer<PsiClass>> tagPointers;
        private final ConcurrentHashMap<String, GherkinGlueSnapshot> byPackage = new ConcurrentHashMap<>();

        private ScopeCache(Project project, GlobalSearchScope scope, @Nullable Module module) {
            this.project = project;
            this.scope = scope;
            this.module = module;
            this.tags = JavaPsiMetaTagReader.scan(project, scope);
            SmartPointerManager pointers = SmartPointerManager.getInstance(project);
            this.tagPointers = new HashMap<>(tags.targets().size());
            tags.targets().forEach((id, cls) -> tagPointers.put(id, pointers.createSmartPsiElementPointer(cls)));
        }

        GherkinGlueSnapshot forPackage(@Nullable String featurePackage) {
            String key = featurePackage != null ? featurePackage : NULL_PACKAGE_KEY;
            GherkinGlueSnapshot cached = byPackage.get(key);
            if (cached != null) {
                return cached;
            }
            GherkinGlueSnapshot created = buildSnapshot(featurePackage);
            GherkinGlueSnapshot existing = byPackage.putIfAbsent(key, created);
            return existing != null ? existing : created;
        }

        private GherkinGlueSnapshot buildSnapshot(@Nullable String featurePackage) {
            JavaPsiStepReader.Result steps = JavaPsiStepReader.scan(
                    project, scope, module, featurePackage, tags.tagTypes());

            GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                    .tagTypes(tags.tagTypes())
                    .stepTypes(steps.stepTypes())
                    .replaceParameterTypes(steps.parameterTypes())
                    .docStringTypes(steps.docStringTypes())
                    .build();

            SmartPointerManager pointers = SmartPointerManager.getInstance(project);
            Map<String, SmartPsiElementPointer<PsiMethod>> stepPointers = new HashMap<>(steps.targets().size());
            steps.targets().forEach((id, method) -> stepPointers.put(id, pointers.createSmartPsiElementPointer(method)));

            return new GherkinGlueSnapshot(
                    vocabulary,
                    steps.unavailableSteps(),
                    steps.unavailableDocStringTypes(),
                    id -> resolvePointer(stepPointers.get(id)),
                    id -> resolvePointer(tagPointers.get(id)),
                    (id, name) -> attribute(resolvePointer(tagPointers.get(id)), name));
        }
    }

    /**
     * @param tagType a {@code @Meta} type, or {@code null}
     * @param name    an attribute name, as a tag writes it
     * @return the annotation method declaring it: the type's own, or one of an annotation composing the type
     */
    private static @Nullable PsiMethod attribute(@Nullable PsiElement tagType, @NotNull String name) {
        return tagType instanceof PsiClass psiClass ? attribute(psiClass, name, new HashSet<>()) : null;
    }

    private static @Nullable PsiMethod attribute(PsiClass annotationType, String name, Set<PsiClass> visited) {
        if (!visited.add(annotationType)) {
            return null;
        }
        PsiMethod[] own = annotationType.findMethodsByName(name, false);
        if (own.length > 0) {
            return own[0];
        }
        for (PsiAnnotation composing : annotationType.getAnnotations()) {
            String composingName = composing.getQualifiedName();
            PsiClass composingType = composingName == null || composingName.startsWith("java.lang.annotation.")
                    ? null
                    : composing.resolveAnnotationType();
            PsiMethod found = composingType != null ? attribute(composingType, name, visited) : null;
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static @Nullable PsiElement resolvePointer(@Nullable SmartPsiElementPointer<? extends PsiElement> pointer) {
        if (pointer == null) {
            return null;
        }
        PsiElement element = pointer.getElement();
        return element != null && element.isValid() ? element : null;
    }
}
