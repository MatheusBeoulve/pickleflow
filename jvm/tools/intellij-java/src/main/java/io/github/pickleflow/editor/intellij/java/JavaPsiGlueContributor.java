package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.OrderEnumerator;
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
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinConfigurer;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.glue.rules.FeaturePaths;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Contributes live IntelliJ PSI glue ({@code @Meta} tags, steps, converters, hooks and configurers, Cucumber's
 * included) to Extended Gherkin: read by the shared JVM glue rules, as the indexer reads it, in whatever JVM language
 * the IDE models as classes (Java, Kotlin, Groovy). Cached per module and per feature package (for
 * {@code @Glue(visibility = PACKAGE)}) until a declaration, the project's roots, or indexing change. Editing a feature
 * file, or inside a method's body, never rescans the glue.
 */
public final class JavaPsiGlueContributor implements GherkinGlueContributor {

    @Override
    public GherkinGlueSnapshot contribute(Project project, PsiFile file) {
        if (DumbService.isDumb(project)) {
            return GherkinGlueSnapshot.EMPTY;
        }
        PsiFile original = file.getOriginalFile();
        Module module = ModuleUtilCore.findModuleForFile(original);
        String featurePackage = resolveFeaturePackage(project, original);
        return scopeCache(project, module).forPackage(featurePackage);
    }

    /**
     * Changes with Java declarations (see {@link JavaGlueModificationTracker}), the project's roots (dependencies), and
     * entering or leaving indexing, during which no glue is contributed.
     */
    @Override
    public ModificationTracker modificationTracker(Project project) {
        return glueTracker(project);
    }

    // Static, so the cached-value providers above capture no contributor instance.
    static ModificationTracker glueTracker(Project project) {
        ModificationTracker java = JavaGlueModificationTracker.getInstance(project);
        ModificationTracker roots = ProjectRootManager.getInstance(project);
        ModificationTracker indexing = DumbService.getInstance(project).getModificationTracker();
        return () -> java.getModificationCount() + roots.getModificationCount() + indexing.getModificationCount();
    }

    /**
     * The package of a feature file, as the build names it ({@link FeaturePaths}): its directory's, relative to its
     * source or resource root, each name made an identifier as the build makes it (a directory {@code new} is the
     * package {@code new_}).
     */
    static String resolveFeaturePackage(Project project, PsiFile original) {
        String directory = directory(project, original);
        return directory.isEmpty() ? "" : FeaturePaths.packageOf(directory + "/" + original.getName());
    }

    /** The feature file's directory, relative to its root, as {@code a/b}; empty at a root, or when unknown. */
    private static String directory(Project project, PsiFile original) {
        PsiDirectory dir = original.getContainingDirectory();
        if (dir != null) {
            PsiPackage pkg = JavaDirectoryService.getInstance().getPackage(dir);
            if (pkg != null && !pkg.getQualifiedName().isEmpty()) {
                return pkg.getQualifiedName().replace('.', '/');
            }
            String byDir = PackageIndex.getInstance(project).getPackageNameByDirectory(dir.getVirtualFile());
            if (byDir != null && !byDir.isEmpty()) {
                return byDir.replace('.', '/');
            }
        }
        VirtualFile vfile = original.getVirtualFile();
        if (vfile != null && vfile.getParent() != null) {
            String byDir = PackageIndex.getInstance(project).getPackageNameByDirectory(vfile.getParent());
            if (byDir != null && !byDir.isEmpty()) {
                return byDir.replace('.', '/');
            }
            VirtualFile sourceRoot = ProjectFileIndex.getInstance(project).getSourceRootForFile(vfile);
            if (sourceRoot != null && !sourceRoot.equals(vfile.getParent())) {
                String relative = VfsUtilCore.getRelativePath(vfile.getParent(), sourceRoot, '/');
                if (relative != null) {
                    return relative;
                }
            }
        }
        return "";
    }

    /**
     * @param project the project
     * @param module  a module, or {@code null} for what is in none
     * @return the glue {@code module} sees (its own, its dependencies' and its libraries'), or the project's, as the
     *         shared glue rules read it: read once until glue changes, and shared with its features' snapshots
     */
    static PsiModuleGlue moduleGlue(Project project, @Nullable Module module) {
        return scopeCache(project, module).glue;
    }

    /**
     * @return the glue cache of {@code module}'s features, or of those in no module
     */
    private static ScopeCache scopeCache(Project project, @Nullable Module module) {
        if (module != null) {
            return CachedValuesManager.getManager(project).getCachedValue(module, () ->
                    CachedValueProvider.Result.create(
                            new ScopeCache(project,
                                    GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true), module),
                            glueTracker(project)));
        }
        return CachedValuesManager.getManager(project).getCachedValue(project, () ->
                CachedValueProvider.Result.create(
                        new ScopeCache(project, GlobalSearchScope.allScope(project), null),
                        glueTracker(project)));
    }

    /**
     * The glue of one search scope: a build module's (its dependencies' and libraries' with it), or the project's. It
     * is read once, when it is made, through the shared glue rules (see {@link PsiModuleGlue}); each feature package's
     * snapshot is then only that glue filtered by what reaches the package, made the first time a feature there asks.
     */
    private static final class ScopeCache {
        private static final String NULL_PACKAGE_KEY = "<none>";

        private final Project project;
        private final @Nullable Module module;
        private final PsiModuleGlue glue;
        private final List<TagType> tagTypes;
        private final List<GherkinConfigurer> configurers;
        private final Map<String, SmartPsiElementPointer<PsiClass>> configurerPointers;
        private final SmartPointerManager pointers;
        private final Map<String, SmartPsiElementPointer<PsiClass>> tagPointers;
        /** One pointer for each method, however many packages' snapshots lead to it. */
        private final ConcurrentHashMap<PsiMethod, SmartPsiElementPointer<PsiMethod>> methodPointers =
                new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, GherkinGlueSnapshot> byPackage = new ConcurrentHashMap<>();
        private volatile @Nullable List<PsiModuleGlue> elsewhere;

        private ScopeCache(Project project, GlobalSearchScope scope, @Nullable Module module) {
            this.project = project;
            this.module = module;
            this.glue = new PsiModuleGlue(project, scope, module);
            this.pointers = SmartPointerManager.getInstance(project);
            Map<TagType, PsiClass> tags = glue.tagTypes();
            this.tagTypes = List.copyOf(tags.keySet());
            this.tagPointers = new HashMap<>(tags.size());
            tags.forEach((type, cls) -> tagPointers.put(type.id(), pointers.createSmartPsiElementPointer(cls)));
            Map<GherkinConfigurer, PsiClass> read = glue.configurers();
            this.configurers = List.copyOf(read.keySet());
            this.configurerPointers = new HashMap<>(read.size());
            read.forEach((configurer, implementation) -> configurerPointers.put(configurer.id(),
                    pointers.createSmartPsiElementPointer(implementation)));
        }

        GherkinGlueSnapshot forPackage(@Nullable String featurePackage) {
            String key = featurePackage != null ? featurePackage : NULL_PACKAGE_KEY;
            GherkinGlueSnapshot cached = byPackage.get(key);
            if (cached != null) {
                return cached;
            }
            // built outside the map's lock, as it reads PSI: two features racing build it twice, and one is kept
            GherkinGlueSnapshot created = buildSnapshot(featurePackage != null ? featurePackage : "");
            GherkinGlueSnapshot existing = byPackage.putIfAbsent(key, created);
            return existing != null ? existing : created;
        }

        /**
         * The glue of the other build modules this one depends on, each read for its own features: what of it is no
         * library glue exists, but reaches none of this module's features.
         */
        private List<PsiModuleGlue> elsewhere() {
            List<PsiModuleGlue> read = elsewhere;
            if (read != null) {
                return read;
            }
            List<PsiModuleGlue> others = new ArrayList<>();
            if (module != null) {
                String own = PsiGlueBackend.buildModuleName(module);
                Set<String> seen = new HashSet<>();
                seen.add(own);
                OrderEnumerator.orderEntries(module).recursively().forEachModule(dependency -> {
                    if (seen.add(PsiGlueBackend.buildModuleName(dependency))) {
                        others.add(scopeCache(project, dependency).glue);
                    }
                    return true;
                });
            }
            read = List.copyOf(others);
            elsewhere = read;
            return read;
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

        private GherkinGlueSnapshot buildSnapshot(String featurePackage) {
            PsiModuleGlue.FeatureGlue reaching = glue.forFeature(featurePackage, elsewhere());
            GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                    .tagTypes(tagTypes)
                    .stepTypes(reaching.stepTypes())
                    .replaceParameterTypes(reaching.parameterTypes())
                    .docStringTypes(reaching.docStringTypes())
                    .build();

            Map<String, SmartPsiElementPointer<PsiMethod>> stepPointers = pointers(reaching.targets());
            Map<String, Map<String, SmartPsiElementPointer<PsiMethod>>> parameterTypePointers = new HashMap<>();
            reaching.parameterTypeTargets().forEach((id, methods) -> parameterTypePointers.put(id, pointers(methods)));
            Map<String, PsiModuleGlue.ArgumentConverters<SmartPsiElementPointer<PsiMethod>>> argumentPointers =
                    new HashMap<>();
            reaching.argumentTargets().forEach((id, converters) -> argumentPointers.put(id, converters.map(this::pointer)));
            Map<String, SmartPsiElementPointer<PsiMethod>> hookPointers = pointers(reaching.hookTargets());

            return GherkinGlueSnapshot.builder(vocabulary)
                    .unavailableSteps(reaching.unavailableSteps())
                    .unavailableDocStringTypes(reaching.unavailableDocStringTypes())
                    .hooks(reaching.hooks())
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
    private static @Nullable PsiEnumConstant constant(@Nullable PsiMethod attribute, String value) {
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
    private static @Nullable PsiMethod attribute(@Nullable PsiElement tagType, String path) {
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
