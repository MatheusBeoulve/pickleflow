package io.pickleflow.editor.intellij.java;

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
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiType;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Contributes live IntelliJ Java PSI glue ({@code @Meta} tags, {@code @Step}s, {@code @ParameterType}s,
 * {@code @DataTableType}s, and {@code @DocStringType}s) to Extended Gherkin, cached per module and per feature package
 * (for {@code @Glue(visibility = PACKAGE)}) until a Java declaration, the project's roots, or indexing change. Editing
 * a feature file, or inside a Java method's body, never rescans the glue.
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
     * Changes with Java declarations (see {@link JavaGlueModificationTracker}), the project's roots (dependencies), and
     * entering or leaving indexing, during which no glue is contributed.
     */
    @Override
    public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
        return glueTracker(project);
    }

    // Static, so the cached-value providers above capture no contributor instance.
    static ModificationTracker glueTracker(Project project) {
        ModificationTracker java = JavaGlueModificationTracker.getInstance(project);
        ModificationTracker roots = ProjectRootManager.getInstance(project);
        ModificationTracker indexing = DumbService.getInstance(project).getModificationTracker();
        return () -> java.getModificationCount() + roots.getModificationCount() + indexing.getModificationCount();
    }

    static @NotNull String resolveFeaturePackage(@NotNull Project project, @NotNull PsiFile original) {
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

    /**
     * The glue of one search scope: a build module's (its dependencies' and libraries' with it), or the project's. Its
     * tags, steps, converters, hooks and configurers are read once, when it is made; each feature package's snapshot is then only
     * that glue filtered by what reaches the package, made the first time a feature there asks.
     */
    private static final class ScopeCache {
        private static final String NULL_PACKAGE_KEY = "<none>";

        private final @Nullable Module module;
        private final JavaPsiMetaTagReader.Result tags;
        private final JavaPsiStepReader.ModuleGlue steps;
        private final List<JavaPsiHookReader.ModuleHook> hooks;
        private final List<GherkinConfigurer> configurers;
        private final Map<String, SmartPsiElementPointer<PsiClass>> configurerPointers;
        private final SmartPointerManager pointers;
        private final Map<String, SmartPsiElementPointer<PsiClass>> tagPointers;
        /** One pointer for each method, however many packages' snapshots lead to it. */
        private final ConcurrentHashMap<PsiMethod, SmartPsiElementPointer<PsiMethod>> methodPointers =
                new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, GherkinGlueSnapshot> byPackage = new ConcurrentHashMap<>();

        private ScopeCache(Project project, GlobalSearchScope scope, @Nullable Module module) {
            this.module = module;
            this.tags = JavaPsiMetaTagReader.scan(project, scope);
            this.steps = JavaPsiStepReader.readModule(project, scope, tags.tagTypes());
            this.hooks = JavaPsiHookReader.readModule(project, scope, tags.tagTypes());
            this.pointers = SmartPointerManager.getInstance(project);
            this.tagPointers = new HashMap<>(tags.targets().size());
            tags.targets().forEach((id, cls) -> tagPointers.put(id, pointers.createSmartPsiElementPointer(cls)));
            // a run applies every configurer wherever it binds: none is narrowed to what reaches a feature
            List<JavaPsiConfigurerReader.ModuleConfigurer> read =
                    JavaPsiConfigurerReader.readModule(project, scope, tags.tagTypes(), tags.targets());
            this.configurers = read.stream().map(JavaPsiConfigurerReader.ModuleConfigurer::configurer).toList();
            this.configurerPointers = new HashMap<>(read.size());
            read.forEach(configurer -> configurerPointers.put(configurer.configurer().id(),
                    pointers.createSmartPsiElementPointer(configurer.implementation())));
        }

        GherkinGlueSnapshot forPackage(@Nullable String featurePackage) {
            String key = featurePackage != null ? featurePackage : NULL_PACKAGE_KEY;
            GherkinGlueSnapshot cached = byPackage.get(key);
            if (cached != null) {
                return cached;
            }
            // built outside the map's lock, as it reads PSI: two features racing build it twice, and one is kept
            GherkinGlueSnapshot created = buildSnapshot(featurePackage);
            GherkinGlueSnapshot existing = byPackage.putIfAbsent(key, created);
            return existing != null ? existing : created;
        }

        private SmartPsiElementPointer<PsiMethod> pointer(PsiMethod method) {
            SmartPsiElementPointer<PsiMethod> cached = methodPointers.get(method);
            if (cached != null) {
                return cached;
            }
            SmartPsiElementPointer<PsiMethod> existing =
                    methodPointers.putIfAbsent(method, pointers.createSmartPsiElementPointer(method));
            return existing != null ? existing : methodPointers.get(method);
        }

        private <K> Map<K, SmartPsiElementPointer<PsiMethod>> pointers(Map<K, PsiMethod> methods) {
            Map<K, SmartPsiElementPointer<PsiMethod>> result = new HashMap<>(methods.size());
            methods.forEach((key, method) -> result.put(key, pointer(method)));
            return result;
        }

        private GherkinGlueSnapshot buildSnapshot(@Nullable String featurePackage) {
            JavaPsiStepReader.Result reaching = JavaPsiStepReader.forFeature(steps, module, featurePackage);
            JavaPsiHookReader.Result hooksReaching = JavaPsiHookReader.forFeature(hooks, module, featurePackage);
            GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                    .tagTypes(tags.tagTypes())
                    .stepTypes(reaching.stepTypes())
                    .replaceParameterTypes(reaching.parameterTypes())
                    .docStringTypes(reaching.docStringTypes())
                    .build();

            Map<String, SmartPsiElementPointer<PsiMethod>> stepPointers = pointers(reaching.targets());
            Map<String, Map<String, SmartPsiElementPointer<PsiMethod>>> parameterTypePointers = new HashMap<>();
            reaching.parameterTypeTargets().forEach((id, methods) -> parameterTypePointers.put(id, pointers(methods)));
            Map<String, JavaPsiConverterReader.ArgumentConverters<SmartPsiElementPointer<PsiMethod>>> argumentPointers =
                    new HashMap<>();
            reaching.argumentTargets().forEach((id, converters) -> argumentPointers.put(id, converters.map(this::pointer)));
            Map<String, SmartPsiElementPointer<PsiMethod>> hookPointers = pointers(hooksReaching.targets());

            return GherkinGlueSnapshot.builder(vocabulary)
                    .unavailableSteps(reaching.unavailableSteps())
                    .unavailableDocStringTypes(reaching.unavailableDocStringTypes())
                    .hooks(hooksReaching.hooks())
                    .configurers(configurers)
                    .stepResolver(id -> resolvePointer(stepPointers.get(id)))
                    .tagResolver(id -> resolvePointer(tagPointers.get(id)))
                    .attributeResolver((id, name) -> attribute(resolvePointer(tagPointers.get(id)), name))
                    .attributeValueResolver((id, name, value) ->
                            constant(attribute(resolvePointer(tagPointers.get(id)), name), value))
                    .parameterTypeResolver((id, placeholder) -> resolvePointer(
                            parameterTypePointers.getOrDefault(id, Map.of()).get(placeholder)))
                    .docStringTypeResolver((id, contentType) -> {
                        var converters = argumentPointers.get(id);
                        return converters != null ? resolvePointer(converters.docString(contentType)) : null;
                    })
                    .dataTableTypeResolver(id -> {
                        var converters = argumentPointers.get(id);
                        return converters != null ? resolvePointer(converters.table()) : null;
                    })
                    .hookResolver(id -> resolvePointer(hookPointers.get(id)))
                    .configurerResolver(id -> resolvePointer(configurerPointers.get(id)))
                    .build();
        }
    }

    /**
     * @param attribute an attribute of a {@code @Meta} type, or {@code null}
     * @param value     a constant, as a tag gives the attribute it
     * @return the enum constant named {@code value} of the attribute's enum type, or of its array's, or {@code null}
     */
    private static @Nullable PsiEnumConstant constant(@Nullable PsiMethod attribute, @NotNull String value) {
        PsiType type = attribute != null ? attribute.getReturnType() : null;
        if (type instanceof PsiArrayType array) {
            type = array.getComponentType();
        }
        PsiClass enumType = type instanceof PsiClassType classType ? classType.resolve() : null;
        return enumType != null && enumType.isEnum()
                && enumType.findFieldByName(value, false) instanceof PsiEnumConstant constant ? constant : null;
    }

    /**
     * @param tagType a {@code @Meta} type, or {@code null}
     * @param path    an attribute name, as a tag writes it, or the path to an attribute of an object a tag gives one,
     *                such as {@code window.start}
     * @return the annotation method declaring it: the type's own, or one of an annotation composing the type; for a
     *         path, the attribute of the annotation type (or array of it) the one before it returns
     */
    private static @Nullable PsiMethod attribute(@Nullable PsiElement tagType, @NotNull String path) {
        PsiClass owner = tagType instanceof PsiClass psiClass ? psiClass : null;
        PsiMethod attribute = null;
        for (String name : path.split("\\.", -1)) {
            if (owner == null) {
                return null;
            }
            attribute = attribute(owner, name, new HashSet<>());
            PsiType type = attribute != null ? attribute.getReturnType() : null;
            if (type instanceof PsiArrayType array) {
                type = array.getComponentType();
            }
            owner = type instanceof PsiClassType classType ? classType.resolve() : null;
        }
        return attribute;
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
