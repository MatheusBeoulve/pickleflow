package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiLiteral;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiPrimitiveType;
import com.intellij.psi.PsiRecordComponent;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.PsiWildcardType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiSearchHelper;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import io.pickleflow.glue.model.api.ClassKind;
import io.pickleflow.glue.model.api.GlueBackend;
import io.pickleflow.glue.model.api.JvmModifier;
import io.pickleflow.glue.model.api.JvmType;
import io.pickleflow.glue.model.api.Unresolved;
import io.pickleflow.glue.rules.JvmTypes;
import org.jetbrains.uast.UEnumConstant;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UReferenceExpression;
import org.jetbrains.uast.UastContextKt;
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
                    found.add(type);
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
                if (composed.isAnnotationType() && carriers.add(composed)) {
                    queue.add(composed);
                }
            }
        }
        return carriers;
    }

    private static void addWithNested(PsiClass type, Set<PsiClass> found) {
        found.add(type);
        for (PsiClass nested : type.getInnerClasses()) {
            addWithNested(nested, found);
        }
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
        return type.getContainingClass();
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
     * The annotations of a class's package: of the {@code package-info.java} beside it, or of its package's in the
     * class's module; for a library's class, of its package's {@code package-info}.
     */
    private @Nullable PsiModifierList packageAnnotationList(PsiClass type) {
        VirtualFile file = sourceFile(type);
        PsiElement navigation = type.getNavigationElement();
        PsiFile psiFile = (navigation != null ? navigation : type).getContainingFile();
        PsiDirectory dir = psiFile != null ? psiFile.getContainingDirectory() : null;
        if (dir != null) {
            PsiModifierList beside = packageInfoAnnotations(dir);
            if (beside != null) {
                return beside;
            }
        }
        String packageName = packageName(type);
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
                PsiModifierList annotations = packageInfoAnnotations(pkgDir);
                if (annotations != null) {
                    return annotations;
                }
            }
            return null;
        }
        return pkg.getAnnotationList();
    }

    private static @Nullable PsiModifierList packageInfoAnnotations(PsiDirectory dir) {
        if (!(dir.findFile("package-info.java") instanceof PsiJavaFile packageInfo)) {
            return null;
        }
        PsiPackageStatement statement = packageInfo.getPackageStatement();
        return statement != null ? statement.getAnnotationList() : null;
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
            cached = new Optional(facade.findClass(binaryName.replace('$', '.'), scope));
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
        return usage.resolveAnnotationType();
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
        Map<String, Object> explicit = new LinkedHashMap<>();
        PsiClass type = usage.resolveAnnotationType();
        for (PsiNameValuePair pair : usage.getParameterList().getAttributes()) {
            String name = pair.getName() != null ? pair.getName() : "value";
            PsiAnnotationMemberValue written = usage.findDeclaredAttributeValue(pair.getName());
            if (written == null) {
                written = pair.getValue();
            }
            explicit.put(name, value(written, attributeType(type, name)));
        }
        return explicit;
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
                PsiMethod method = attributeMethod(type, member.name());
                rawDefault = method instanceof PsiAnnotationMethod annotationMethod
                        ? value(annotationMethod.getDefaultValue(), annotationMethod.getReturnType())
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

    // ---- values ----

    private static @Nullable PsiMethod attributeMethod(@Nullable PsiClass type, String name) {
        if (type == null) {
            return null;
        }
        for (PsiMethod method : type.findMethodsByName(name, false)) {
            if (method.getParameterList().isEmpty() && !method.hasModifierProperty(PsiModifier.STATIC)) {
                return method;
            }
        }
        return null;
    }

    private static @Nullable PsiType attributeType(@Nullable PsiClass type, String name) {
        PsiMethod method = attributeMethod(type, name);
        return method != null ? method.getReturnType() : null;
    }

    /**
     * An attribute value as the glue model has it (see {@link GlueBackend}): one element written for an array
     * attribute is an array of it; what cannot be evaluated, such as a constant being typed, is
     * {@link Unresolved#VALUE}.
     *
     * @param written  the value as written
     * @param expected the attribute's type, or {@code null} when unknown
     */
    private Object value(@Nullable PsiAnnotationMemberValue written, @Nullable PsiType expected) {
        if (expected instanceof PsiArrayType array) {
            PsiType component = array.getComponentType();
            if (written instanceof PsiArrayInitializerMemberValue initializer) {
                List<Object> items = new ArrayList<>();
                for (PsiAnnotationMemberValue item : initializer.getInitializers()) {
                    items.add(value(item, component));
                }
                return items;
            }
            Object single = value(written, component);
            return single instanceof List<?> ? single : List.of(single);
        }
        if (written == null) {
            return Unresolved.VALUE;
        }
        if (written instanceof PsiArrayInitializerMemberValue initializer) {
            List<Object> items = new ArrayList<>();
            for (PsiAnnotationMemberValue item : initializer.getInitializers()) {
                items.add(value(item, null));
            }
            return items;
        }
        if (written instanceof PsiAnnotation nested) {
            return nested;
        }
        if (written instanceof PsiClassObjectAccessExpression classLiteral) {
            return jvm(classLiteral.getOperand().getType());
        }
        // a string names no constant, field or class; its references are what editors contribute to its text, such as
        // a step pattern's placeholders, which are read from the glue being read
        PsiElement target = written instanceof PsiLiteral || written instanceof PsiLanguageInjectionHost ? null
                : resolveReference(written);
        if (target instanceof PsiEnumConstant constant) {
            return constant.getName();
        }
        if (target instanceof PsiClass type && expected != null && isClassType(expected)) {
            // a class literal as Groovy writes it, by the class's name alone
            return JvmTypes.classType(binaryName(type), List.of());
        }
        Object constant = plain(eval.computeConstantExpression(written));
        if (constant == null && target instanceof PsiField field && field.hasModifierProperty(PsiModifier.FINAL)) {
            constant = plain(field.computeConstantValue());
        }
        if (constant == null) {
            constant = uastValue(written);
        }
        PsiElement source = written.getNavigationElement();
        if (constant == null && source != null && !source.equals(written)) {
            // a light class's value, such as Kotlin's, read from the source it stands for
            constant = uastValue(source);
        }
        return constant == null ? Unresolved.VALUE : coerce(constant, expected);
    }

    /**
     * @return {@code constant} when it is a value an annotation attribute holds, else {@code null}: a light class's
     *         evaluator may give its language's own representation, such as Kotlin's of an enum constant
     */
    private static @Nullable Object plain(@Nullable Object constant) {
        return constant instanceof String || constant instanceof Number || constant instanceof Boolean
                || constant instanceof Character ? constant : null;
    }

    private static @Nullable PsiElement resolveReference(PsiElement element) {
        if (element instanceof PsiReference reference) {
            return reference.resolve();
        }
        PsiReference reference = element.getReference();
        return reference != null ? reference.resolve() : null;
    }

    /**
     * A value through UAST, for the languages whose annotation values the Java PSI does not evaluate, such as
     * Kotlin's through its light classes: a constant, or an enum constant's name.
     */
    private static @Nullable Object uastValue(PsiElement written) {
        UExpression expression = UastContextKt.toUElement(written, UExpression.class);
        if (expression == null) {
            return null;
        }
        if (expression instanceof UReferenceExpression reference) {
            PsiElement target = reference.resolve();
            if (target instanceof PsiEnumConstant constant) {
                return constant.getName();
            }
            if (target != null && UastContextKt.toUElement(target) instanceof UEnumConstant constant) {
                return constant.getName();
            }
        }
        return plain(expression.evaluate());
    }

    private static boolean isClassType(PsiType type) {
        return type instanceof PsiClassType classType && classType.rawType().equalsToText("java.lang.Class");
    }

    private static Object coerce(Object constant, @Nullable PsiType expected) {
        if (constant instanceof Number number && expected != null) {
            if (PsiTypes.byteType().equals(expected)) {
                return number.byteValue();
            }
            if (PsiTypes.shortType().equals(expected)) {
                return number.shortValue();
            }
            if (PsiTypes.intType().equals(expected)) {
                return number.intValue();
            }
            if (PsiTypes.longType().equals(expected)) {
                return number.longValue();
            }
            if (PsiTypes.floatType().equals(expected)) {
                return number.floatValue();
            }
            if (PsiTypes.doubleType().equals(expected)) {
                return number.doubleValue();
            }
        }
        return constant;
    }

    // ---- types ----

    /**
     * @param type a PSI type
     * @return the same type, without its type annotations
     */
    JvmType jvm(PsiType type) {
        if (type instanceof PsiPrimitiveType primitive) {
            return JvmTypes.primitive(primitive.getName());
        }
        if (type instanceof PsiArrayType array) {
            return JvmTypes.arrayOf(jvm(array.getComponentType()));
        }
        if (type instanceof PsiWildcardType wildcard) {
            PsiType bound = wildcard.getBound();
            if (bound == null || (wildcard.isExtends() && bound.equalsToText(OBJECT))) {
                return new JvmType(JvmType.Kind.WILDCARD, "?", List.of(), null);
            }
            return new JvmType(JvmType.Kind.WILDCARD, wildcard.isSuper() ? "? super" : "? extends",
                    List.of(jvm(bound)), null);
        }
        if (type instanceof PsiClassType classType) {
            PsiClass resolvedType = classType.resolve();
            if (resolvedType instanceof PsiTypeParameter variable) {
                String name = variable.getName();
                List<JvmType> bounds = new ArrayList<>();
                for (PsiClassType bound : variable.getExtendsListTypes()) {
                    bounds.add(jvm(bound));
                }
                if (bounds.isEmpty()) {
                    bounds.add(JvmTypes.classType(OBJECT, List.of()));
                }
                return new JvmType(JvmType.Kind.TYPE_VARIABLE, name != null ? name : "", bounds, null);
            }
            if (resolvedType == null) {
                return new JvmType(JvmType.Kind.UNRESOLVED, classType.getCanonicalText(), List.of(), null);
            }
            List<JvmType> arguments = new ArrayList<>();
            for (PsiType argument : classType.getParameters()) {
                arguments.add(jvm(argument));
            }
            return JvmTypes.classType(binaryName(resolvedType), arguments);
        }
        return new JvmType(JvmType.Kind.UNRESOLVED, type.getCanonicalText(), List.of(), null);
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
