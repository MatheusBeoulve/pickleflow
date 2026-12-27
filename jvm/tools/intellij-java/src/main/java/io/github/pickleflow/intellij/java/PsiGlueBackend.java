package io.github.pickleflow.intellij.java;

import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiRecordComponent;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiSearchHelper;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.PsiTreeUtil;
import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.tags.TagTypeReader;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Unresolved;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The {@link GlueBackend} of the editor: glue read from IntelliJ PSI, sources being edited and libraries alike, in
 * every JVM language whose classes the IDE models as {@link PsiClass}es (Java, and Kotlin and Groovy through their
 * light classes), so the editor sees what the indexer reads from the same code once it is compiled.
 *
 * <p>The classes of the build module being read for are {@link Origin#LOCAL}: those of the module, and of its other
 * source sets ({@code main} and {@code test} of one Gradle or Maven project). The classes of other build modules and
 * of libraries are {@link Origin#EXTERNAL}.</p>
 *
 * <p>Made and used inside one read action: it caches what it reads, which a change of the code makes stale.</p>
 */
final class PsiGlueBackend implements GlueBackend<PsiClass, PsiMethod, PsiAnnotation> {

    private static final String OBJECT = "java.lang.Object";

    private final Project project;
    private final JavaPsiFacade facade;
    private final GlobalSearchScope scope;
    private final @Nullable String localModule;
    private final PsiConstantEvaluationHelper eval;
    private final JavaPsiAnnotationModel tagModel;
    private final Map<PsiClass, Optional> buildModules = new HashMap<>();
    private final Map<String, Optional> resolved = new HashMap<>();
    private final Map<PsiClass, List<PsiMethod>> implicitConstructors = new HashMap<>();
    private final Map<PsiAnnotation, Map<String, Object>> values = new HashMap<>();
    private final Map<PsiClass, List<AnnotationModel.Member>> attributes = new HashMap<>();
    private final Map<String, TagType> tagTypes = new HashMap<>();
    private final Map<String, PsiClass> canonicalClasses = new HashMap<>();

    /** A cached answer that may be {@code null}. */
    private record Optional(@Nullable Object value) {}

    /**
     * @param project the project
     * @param scope   where glue is read from: a build module with its dependencies and libraries, or the project
     * @param module  the build module being read for, whose classes are {@link Origin#LOCAL}; {@code null} for none,
     *                when only library glue applies
     */
    PsiGlueBackend(Project project, GlobalSearchScope scope, @Nullable Module module) {
        this.project = project;
        this.facade = JavaPsiFacade.getInstance(project);
        this.scope = scope;
        this.localModule = module == null ? null : buildModuleName(module);
        this.eval = facade.getConstantEvaluationHelper();
        this.tagModel = new JavaPsiAnnotationModel(eval);
    }

    /**
     * @param module an IntelliJ module
     * @return the build module it belongs to, as {@link #buildModule} names it: one name for the source sets of one
     *         Gradle or Maven project
     */
    static String buildModuleName(Module module) {
        try {
            String path = ExternalSystemApiUtil.getExternalProjectPath(module);
            if (path != null) {
                return path;
            }
        } catch (RuntimeException ignored) {
            // not imported from a build: the module is its own build module
        }
        return module.getName();
    }

    // ---- discovery ----

    @Override
    public List<PsiClass> classes(Set<String> roots) {
        Set<PsiClass> carriers = carriers(roots);
        Set<PsiClass> found = new LinkedHashSet<>(carriers);
        for (PsiClass carrier : carriers) {
            for (PsiModifierListOwner owner : AnnotatedElementsSearch.searchElements(carrier, scope,
                    PsiMethod.class, PsiClass.class, PsiParameter.class).findAll()) {
                PsiClass type = owner instanceof PsiClass psiClass ? psiClass
                        : PsiTreeUtil.getParentOfType(owner, PsiClass.class, false);
                if (type != null) {
                    found.add(canonical(type));
                }
            }
        }
        // the sources, whatever their language: a class whose file names a carrier may declare glue with it
        Set<String> words = new LinkedHashSet<>();
        for (PsiClass carrier : carriers) {
            String name = carrier.getName();
            if (name != null) {
                words.add(name);
            }
        }
        GlobalSearchScope sources = scope.intersectWith(GlobalSearchScope.projectScope(project));
        PsiSearchHelper search = PsiSearchHelper.getInstance(project);
        for (String word : words) {
            search.processAllFilesWithWord(word, sources, file -> {
                if (file instanceof PsiClassOwner owner) {
                    for (PsiClass type : owner.getClasses()) {
                        addWithNested(type, found);
                    }
                }
                return true;
            }, true);
        }
        return List.copyOf(found);
    }

    /** The roots, and the annotation types composed with them, directly or through others. */
    private Set<PsiClass> carriers(Set<String> roots) {
        Set<PsiClass> carriers = new LinkedHashSet<>();
        Deque<PsiClass> queue = new ArrayDeque<>();
        for (String root : roots) {
            PsiClass type = resolve(root);
            if (type != null && carriers.add(type)) {
                queue.add(type);
            }
        }
        while (!queue.isEmpty()) {
            PsiClass carrier = queue.poll();
            for (PsiClass composed : AnnotatedElementsSearch.searchPsiClasses(carrier, scope).findAll()) {
                PsiClass canonical = canonical(composed);
                if (canonical.isAnnotationType() && carriers.add(canonical)) {
                    queue.add(canonical);
                }
            }
        }
        return carriers;
    }

    private void addWithNested(PsiClass type, Set<PsiClass> found) {
        found.add(canonical(type));
        for (PsiClass nested : type.getInnerClasses()) {
            addWithNested(nested, found);
        }
    }

    private PsiClass canonical(PsiClass type) {
        String id = binaryName(type);
        if (id.isEmpty()) {
            return type;
        }
        PsiClass known = canonicalClasses.get(id);
        if (known != null) {
            return known;
        }
        canonicalClasses.put(id, type);
        return type;
    }

    // ---- classes ----

    @Override
    public Origin origin(PsiClass type) {
        String module = buildModule(type);
        return module != null && module.equals(localModule) ? Origin.LOCAL : Origin.EXTERNAL;
    }

    @Override
    public @Nullable String buildModule(PsiClass type) {
        Optional cached = buildModules.get(type);
        if (cached == null) {
            cached = new Optional(readBuildModule(type));
            buildModules.put(type, cached);
        }
        return (String) cached.value();
    }

    private @Nullable String readBuildModule(PsiClass type) {
        VirtualFile file = sourceFile(type);
        if (file == null || !ProjectFileIndex.getInstance(project).isInContent(file)) {
            return null;
        }
        Module module = ModuleUtilCore.findModuleForFile(file, project);
        return module == null ? null : buildModuleName(module);
    }

    /** The file a class is written in: for a light class of Kotlin or Groovy, its source file, not the light one. */
    private static @Nullable VirtualFile sourceFile(PsiElement element) {
        PsiElement navigation = element.getNavigationElement();
        PsiFile file = (navigation != null ? navigation : element).getContainingFile();
        if (file == null) {
            return null;
        }
        VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
        return virtualFile != null ? virtualFile : file.getViewProvider().getVirtualFile();
    }

    @Override
    public ClassKind kind(PsiClass type) {
        if (type.isAnnotationType()) {
            return ClassKind.ANNOTATION;
        }
        if (type.isInterface()) {
            return ClassKind.INTERFACE;
        }
        if (type.isEnum()) {
            return ClassKind.ENUM;
        }
        return type.isRecord() ? ClassKind.RECORD : ClassKind.CLASS;
    }

    @Override
    public Set<JvmModifier> classModifiers(PsiClass type) {
        return modifiers(type);
    }

    @Override
    public @Nullable PsiClass enclosingClass(PsiClass type) {
        PsiClass enclosing = type.getContainingClass();
        return enclosing != null ? canonical(enclosing) : null;
    }

    @Override
    public String packageName(PsiClass type) {
        PsiClass top = type;
        while (top.getContainingClass() != null) {
            top = top.getContainingClass();
        }
        String qualified = top.getQualifiedName();
        String name = top.getName();
        if (qualified != null && name != null && qualified.endsWith(name)) {
            int end = qualified.length() - name.length() - 1;
            return end > 0 ? qualified.substring(0, end) : "";
        }
        return top.getContainingFile() instanceof PsiClassOwner owner ? owner.getPackageName() : "";
    }

    @Override
    public List<PsiAnnotation> packageAnnotations(PsiClass type) {
        PsiModifierList annotations = packageAnnotationList(type);
        return annotations == null ? List.of() : List.of(annotations.getAnnotations());
    }

    /**
     * The annotations of a class's package: of the {@code package-info.java} beside it when it is of that package, or
     * of its package's in the class's module; for a library's class, of its package's {@code package-info}. A Kotlin
     * file's package need not be its directory's, and the build reads the package-info of the package.
     */
    private @Nullable PsiModifierList packageAnnotationList(PsiClass type) {
        VirtualFile file = sourceFile(type);
        PsiElement navigation = type.getNavigationElement();
        PsiFile psiFile = (navigation != null ? navigation : type).getContainingFile();
        PsiDirectory dir = psiFile != null ? psiFile.getContainingDirectory() : null;
        String packageName = packageName(type);
        if (dir != null) {
            PsiModifierList beside = packageInfoAnnotations(dir, packageName);
            if (beside != null) {
                return beside;
            }
        }
        if (packageName.isEmpty()) {
            return null;
        }
        PsiPackage pkg = facade.findPackage(packageName);
        if (pkg == null) {
            return null;
        }
        Module module = file != null && ProjectFileIndex.getInstance(project).isInContent(file)
                ? ModuleUtilCore.findModuleForFile(file, project)
                : null;
        if (module != null) {
            for (PsiDirectory pkgDir : pkg.getDirectories(GlobalSearchScope.moduleScope(module))) {
                PsiModifierList annotations = packageInfoAnnotations(pkgDir, packageName);
                if (annotations != null) {
                    return annotations;
                }
            }
            return null;
        }
        return pkg.getAnnotationList();
    }

    /** The annotations of the {@code package-info.java} in {@code dir}, when it declares {@code packageName}. */
    private static @Nullable PsiModifierList packageInfoAnnotations(PsiDirectory dir, String packageName) {
        if (!(dir.findFile("package-info.java") instanceof PsiJavaFile packageInfo)) {
            return null;
        }
        PsiPackageStatement statement = packageInfo.getPackageStatement();
        return statement != null && statement.getPackageName().equals(packageName)
                ? statement.getAnnotationList()
                : null;
    }

    @Override
    public List<String> supertypes(PsiClass type) {
        List<String> supertypes = new ArrayList<>();
        PsiClass superClass = type.getSuperClass();
        if (superClass != null) {
            supertypes.add(binaryName(superClass));
        } else if (!OBJECT.equals(type.getQualifiedName())) {
            supertypes.add(OBJECT);
        }
        for (PsiClass implemented : type.getInterfaces()) {
            supertypes.add(binaryName(implemented));
        }
        return supertypes;
    }

    @Override
    public @Nullable PsiClass resolve(String binaryName) {
        Optional cached = resolved.get(binaryName);
        if (cached == null) {
            PsiClass found = facade.findClass(binaryName.replace('$', '.'), scope);
            cached = new Optional(found != null ? canonical(found) : null);
            resolved.put(binaryName, cached);
        }
        return (PsiClass) cached.value();
    }

    @Override
    public List<PsiMethod> methods(PsiClass type) {
        List<PsiMethod> methods = new ArrayList<>();
        for (PsiMethod method : type.getMethods()) {
            if (!method.isConstructor()) {
                methods.add(method);
            }
        }
        return methods;
    }

    @Override
    public List<PsiMethod> constructors(PsiClass type) {
        PsiMethod[] declared = type.getConstructors();
        if (declared.length > 0) {
            return List.of(declared);
        }
        if (type.isInterface() || type.isAnnotationType()) {
            return List.of();
        }
        // the constructor the compiler writes: no parameters, or a record's components, as accessible as the class
        return implicitConstructors.computeIfAbsent(type, owner -> {
            String access = owner.isEnum() ? PsiModifier.PRIVATE
                    : owner.hasModifierProperty(PsiModifier.PUBLIC) ? PsiModifier.PUBLIC
                    : owner.hasModifierProperty(PsiModifier.PROTECTED) ? PsiModifier.PROTECTED
                    : owner.hasModifierProperty(PsiModifier.PRIVATE) ? PsiModifier.PRIVATE
                    : "";
            StringBuilder text = new StringBuilder(access);
            text.append(access.isEmpty() ? "" : " ").append(owner.getName()).append('(');
            if (owner.isRecord()) {
                PsiRecordComponent[] components = owner.getRecordComponents();
                for (int i = 0; i < components.length; i++) {
                    text.append(i == 0 ? "" : ", ").append(components[i].getType().getCanonicalText())
                            .append(' ').append(components[i].getName());
                }
            }
            text.append(") {}");
            return List.of(facade.getElementFactory().createMethodFromText(text.toString(), owner));
        });
    }

    @Override
    public List<String> recordComponents(PsiClass type) {
        if (!type.isRecord()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (PsiRecordComponent component : type.getRecordComponents()) {
            names.add(component.getName());
        }
        return names;
    }

    @Override
    public @Nullable TagType tagType(PsiClass type) {
        if (!type.isAnnotationType() || type.hasModifierProperty(PsiModifier.PRIVATE)
                || !TagTypeReader.isMeta(tagModel, type)) {
            return null;
        }
        try {
            return readTagType(type);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Objects.requireNonNullElse(e.getMessage(), e.toString()), e);
        }
    }

    private TagType readTagType(PsiClass type) {
        String name = binaryName(type);
        TagType known = tagTypes.get(name);
        if (known != null) {
            return known;
        }
        TagType read = TagTypeReader.read(tagModel, type, this::readTagType);
        tagTypes.put(name, read);
        return read;
    }

    // ---- methods ----

    @Override
    public String name(PsiMethod method) {
        return method.isConstructor() ? "<init>" : method.getName();
    }

    @Override
    public Set<JvmModifier> methodModifiers(PsiMethod method) {
        return modifiers(method);
    }

    @Override
    public List<JvmType> parameterTypes(PsiMethod method) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        List<JvmType> types = new ArrayList<>(parameters.length);
        for (PsiParameter parameter : parameters) {
            types.add(jvm(parameter.getType()));
        }
        return types;
    }

    @Override
    public JvmType returnType(PsiMethod method) {
        PsiType type = method.getReturnType();
        return type == null ? JvmTypes.primitive("void") : jvm(type);
    }

    @Override
    public @Nullable String parameterName(PsiMethod method, int index) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        return index < parameters.length ? parameters[index].getName() : null;
    }

    @Override
    public List<PsiAnnotation> annotations(PsiMethod method) {
        return List.of(method.getAnnotations());
    }

    @Override
    public List<PsiAnnotation> parameterAnnotations(PsiMethod method, int index) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        return index < parameters.length ? List.of(parameters[index].getAnnotations()) : List.of();
    }

    @Override
    public List<PsiAnnotation> fieldAnnotations(PsiClass type) {
        List<PsiAnnotation> found = new ArrayList<>();
        for (PsiField field : type.getFields()) {
            found.addAll(List.of(field.getAnnotations()));
        }
        return found;
    }

    // ---- annotations ----

    @Override
    public String binaryName(PsiClass type) {
        return JavaPsiAnnotationModel.classId(type);
    }

    @Override
    public String simpleName(PsiClass type) {
        String name = type.getName();
        return name != null ? name : "";
    }

    @Override
    public List<PsiAnnotation> directAnnotations(PsiClass type) {
        return List.of(type.getAnnotations());
    }

    @Override
    public String annotationName(PsiAnnotation usage) {
        PsiClass type = usage.resolveAnnotationType();
        if (type != null) {
            return binaryName(type);
        }
        String name = usage.getQualifiedName();
        return name != null ? name : "";
    }

    @Override
    public @Nullable PsiClass annotationType(PsiAnnotation usage) {
        PsiClass resolvedType = usage.resolveAnnotationType();
        return resolvedType != null ? canonical(resolvedType) : null;
    }

    @Override
    public Map<String, Object> annotationValues(PsiAnnotation usage) {
        Map<String, Object> cached = values.get(usage);
        if (cached != null) {
            return cached;
        }
        Map<String, Object> all = new LinkedHashMap<>();
        PsiClass type = usage.resolveAnnotationType();
        if (type != null) {
            for (AnnotationModel.Member member : attributes(type)) {
                Object rawDefault = member.rawDefaultValue();
                if (rawDefault != null) {
                    all.put(member.name(), rawDefault);
                }
            }
        }
        all.putAll(explicitValues(usage));
        Map<String, Object> result = Map.copyOf(all);
        values.put(usage, result);
        return result;
    }

    @Override
    public Map<String, Object> explicitValues(PsiAnnotation usage) {
        return UastAnnotationReader.explicitValues(usage, eval, Unresolved.VALUE);
    }

    @Override
    public List<AnnotationModel.Member> attributes(PsiClass type) {
        List<AnnotationModel.Member> cached = attributes.get(type);
        if (cached != null) {
            return cached;
        }
        List<AnnotationModel.Member> members = new ArrayList<>();
        for (AnnotationModel.Member member : tagModel.attributes(type)) {
            Object rawDefault = null;
            if (member.hasDefault()) {
                PsiMethod method = UastAnnotationReader.attributeMethod(type, member.name());
                rawDefault = method instanceof PsiAnnotationMethod annotationMethod
                        ? UastAnnotationReader.evaluate(annotationMethod.getDefaultValue(),
                                annotationMethod.getReturnType(), eval, Unresolved.VALUE)
                        : null;
            }
            members.add(new AnnotationModel.Member(member.name(), member.description(), rawDefault,
                    member.hasDefault(), member.aliasFor()));
        }
        List<AnnotationModel.Member> result = List.copyOf(members);
        attributes.put(type, result);
        return result;
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        return rawValue;
    }

    @Override
    public List<PsiAnnotation> repeatedAnnotations(PsiAnnotation usage) {
        Object value = annotationValues(usage).get("value");
        List<PsiAnnotation> nested = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof PsiAnnotation annotation) {
                    nested.add(annotation);
                }
            }
        } else if (value instanceof PsiAnnotation annotation) {
            nested.add(annotation);
        }
        return nested;
    }

    @Override
    public @Nullable PsiAnnotation nested(Object value) {
        return value instanceof PsiAnnotation annotation ? annotation : null;
    }

    // ---- types ----

    /**
     * @param type a PSI type
     * @return the same type, without its type annotations
     */
    JvmType jvm(PsiType type) {
        return UastAnnotationReader.jvmType(type);
    }

    private static Set<JvmModifier> modifiers(PsiModifierListOwner owner) {
        Set<JvmModifier> modifiers = EnumSet.noneOf(JvmModifier.class);
        if (owner.hasModifierProperty(PsiModifier.PUBLIC)) {
            modifiers.add(JvmModifier.PUBLIC);
        }
        if (owner.hasModifierProperty(PsiModifier.PROTECTED)) {
            modifiers.add(JvmModifier.PROTECTED);
        }
        if (owner.hasModifierProperty(PsiModifier.PRIVATE)) {
            modifiers.add(JvmModifier.PRIVATE);
        }
        if (owner.hasModifierProperty(PsiModifier.STATIC)) {
            modifiers.add(JvmModifier.STATIC);
        }
        if (owner.hasModifierProperty(PsiModifier.ABSTRACT)) {
            modifiers.add(JvmModifier.ABSTRACT);
        }
        if (owner.hasModifierProperty(PsiModifier.FINAL)) {
            modifiers.add(JvmModifier.FINAL);
        }
        return modifiers;
    }
}
