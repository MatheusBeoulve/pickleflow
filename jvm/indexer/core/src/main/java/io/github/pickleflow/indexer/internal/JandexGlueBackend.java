package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmType;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.FieldInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.RecordComponentInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The {@link GlueBackend} of the indexer: glue read from the Jandex index of the classes being indexed and of the
 * class path's indexed entries, types resolved through the class path when no index has them.
 *
 * <p>The classes being indexed are {@link Origin#LOCAL}; those of an index marked with this project's name, such as
 * the main classes its tests are indexed with, are {@link Origin#MODULE}; the rest are {@link Origin#EXTERNAL}.</p>
 */
public final class JandexGlueBackend implements GlueBackend<ClassInfo, MethodInfo, AnnotationInstance> {

    private final IndexView index;
    private final JandexAnnotationModel annotations;
    private final JandexTagTypes tagTypes;
    private final Set<DotName> localClasses;
    private final Map<DotName, String> externalProjects;
    private final String thisProject;
    private final IdentityHashMap<AnnotationInstance, Map<String, Object>> valuesCache = new IdentityHashMap<>();
    private final Map<DotName, List<AnnotationModel.Member>> attributesCache = new LinkedHashMap<>();

    /**
     * @param index            the classes being indexed, with the class path's indexed entries
     * @param annotations      the annotation model over {@code index}
     * @param localClasses     the names of the classes being indexed
     * @param externalProjects the names of the class path's indexed classes, each with the project its index is
     *                         marked with, empty when unmarked
     * @param thisProject      the name of the project being indexed
     */
    public JandexGlueBackend(IndexView index, JandexAnnotationModel annotations, Set<DotName> localClasses,
                      Map<DotName, String> externalProjects, String thisProject) {
        this.index = Objects.requireNonNull(index, "index");
        this.annotations = Objects.requireNonNull(annotations, "annotations");
        this.tagTypes = new JandexTagTypes(index, annotations);
        this.localClasses = Set.copyOf(localClasses);
        this.externalProjects = Map.copyOf(externalProjects);
        this.thisProject = Objects.requireNonNull(thisProject, "thisProject");
    }

    @Override
    public List<ClassInfo> classes(Set<String> roots) {
        return List.copyOf(index.getKnownClasses());
    }

    @Override
    public Origin origin(ClassInfo type) {
        if (localClasses.contains(type.name())) {
            return Origin.LOCAL;
        }
        return thisProject.equals(externalProjects.get(type.name())) ? Origin.MODULE : Origin.EXTERNAL;
    }

    @Override
    public @Nullable String buildModule(ClassInfo type) {
        if (localClasses.contains(type.name())) {
            return thisProject;
        }
        String project = externalProjects.get(type.name());
        return project == null || project.isEmpty() ? null : project;
    }

    @Override
    public ClassKind kind(ClassInfo type) {
        if (type.isAnnotation()) {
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
    public Set<JvmModifier> classModifiers(ClassInfo type) {
        return modifiers(type.flags());
    }

    @Override
    public @Nullable ClassInfo enclosingClass(ClassInfo type) {
        DotName enclosing = type.enclosingClass();
        return enclosing == null ? null : index.getClassByName(enclosing);
    }

    @Override
    public String packageName(ClassInfo type) {
        String name = type.name().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(0, dot);
    }

    @Override
    public List<AnnotationInstance> packageAnnotations(ClassInfo type) {
        String pkg = packageName(type);
        if (pkg.isEmpty()) {
            return List.of();
        }
        ClassInfo packageInfo = index.getClassByName(DotName.createSimple(pkg + ".package-info"));
        return packageInfo == null ? List.of() : packageInfo.declaredAnnotations();
    }

    @Override
    public List<String> supertypes(ClassInfo type) {
        List<String> supertypes = new ArrayList<>();
        if (type.superName() != null) {
            supertypes.add(type.superName().toString());
        }
        for (DotName name : type.interfaceNames()) {
            supertypes.add(name.toString());
        }
        return supertypes;
    }

    @Override
    public @Nullable ClassInfo resolve(String binaryName) {
        return annotations.resolve(DotName.createSimple(binaryName));
    }

    @Override
    public List<MethodInfo> methods(ClassInfo type) {
        List<MethodInfo> methods = new ArrayList<>();
        for (MethodInfo method : type.methods()) {
            if (!method.name().startsWith("<")) {
                methods.add(method);
            }
        }
        return methods;
    }

    @Override
    public List<MethodInfo> constructors(ClassInfo type) {
        List<MethodInfo> constructors = new ArrayList<>();
        for (MethodInfo method : type.methods()) {
            if (method.name().equals("<init>")) {
                constructors.add(method);
            }
        }
        return constructors;
    }

    @Override
    public List<String> recordComponents(ClassInfo type) {
        if (!type.isRecord()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (RecordComponentInfo component : type.recordComponentsInDeclarationOrder()) {
            names.add(component.name());
        }
        return names;
    }

    @Override
    public @Nullable TagType tagType(ClassInfo type) {
        return tagTypes.tagType(type).orElse(null);
    }

    @Override
    public String name(MethodInfo method) {
        return method.name();
    }

    @Override
    public Set<JvmModifier> methodModifiers(MethodInfo method) {
        return modifiers(method.flags());
    }

    @Override
    public List<JvmType> parameterTypes(MethodInfo method) {
        List<JvmType> types = new ArrayList<>(method.parametersCount());
        for (Type type : method.parameterTypes()) {
            types.add(JandexTypes.jvm(type));
        }
        return types;
    }

    @Override
    public JvmType returnType(MethodInfo method) {
        return JandexTypes.jvm(method.returnType());
    }

    @Override
    public @Nullable String parameterName(MethodInfo method, int index) {
        return method.parameterName(index);
    }

    @Override
    public List<AnnotationInstance> annotations(MethodInfo method) {
        return method.declaredAnnotations();
    }

    @Override
    public List<AnnotationInstance> parameterAnnotations(MethodInfo method, int index) {
        List<AnnotationInstance> found = new ArrayList<>();
        for (AnnotationInstance instance : method.annotations()) {
            if (instance.target() != null && instance.target().kind() == AnnotationTarget.Kind.METHOD_PARAMETER
                    && instance.target().asMethodParameter().position() == index) {
                found.add(instance);
            }
        }
        return found;
    }

    @Override
    public List<AnnotationInstance> fieldAnnotations(ClassInfo type) {
        List<AnnotationInstance> found = new ArrayList<>();
        for (FieldInfo field : type.fields()) {
            found.addAll(field.declaredAnnotations());
        }
        return found;
    }

    @Override
    public Map<String, Object> explicitValues(AnnotationInstance usage) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (AnnotationValue value : usage.values()) {
            values.put(value.name(), neutral(JandexAnnotationModel.plain(value)));
        }
        return values;
    }

    @Override
    public @Nullable AnnotationInstance nested(Object value) {
        return value instanceof AnnotationInstance annotation ? annotation : null;
    }

    @Override
    public String binaryName(ClassInfo type) {
        return annotations.binaryName(type);
    }

    @Override
    public String simpleName(ClassInfo type) {
        return annotations.simpleName(type);
    }

    @Override
    public List<AnnotationInstance> directAnnotations(ClassInfo type) {
        return annotations.directAnnotations(type);
    }

    @Override
    public String annotationName(AnnotationInstance usage) {
        return annotations.annotationName(usage);
    }

    @Override
    public @Nullable ClassInfo annotationType(AnnotationInstance usage) {
        return annotations.annotationType(usage);
    }

    @Override
    public Map<String, Object> annotationValues(AnnotationInstance usage) {
        Map<String, Object> cached = valuesCache.get(usage);
        if (cached != null) {
            return cached;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        annotations.values(usage).forEach((name, value) -> values.put(name, neutral(value)));
        valuesCache.put(usage, values);
        return values;
    }

    @Override
    public List<AnnotationModel.Member> attributes(ClassInfo type) {
        List<AnnotationModel.Member> cached = attributesCache.get(type.name());
        if (cached != null) {
            return cached;
        }
        List<AnnotationModel.Member> members = new ArrayList<>();
        for (AnnotationModel.Member member : annotations.attributes(type)) {
            Object rawDefault = member.rawDefaultValue();
            members.add(new AnnotationModel.Member(member.name(), member.description(),
                    rawDefault == null ? null : neutral(rawDefault), member.hasDefault(), member.aliasFor()));
        }
        List<AnnotationModel.Member> result = List.copyOf(members);
        attributesCache.put(type.name(), result);
        return result;
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        Object plain = annotations.plainValue(rawValue);
        return plain == null ? null : neutral(plain);
    }

    @Override
    public List<AnnotationInstance> repeatedAnnotations(AnnotationInstance usage) {
        return annotations.repeatedAnnotations(usage);
    }

    /** A plain Jandex value as the glue model has it: class literals as {@link JvmType}s. */
    private static Object neutral(Object value) {
        if (value instanceof Type type) {
            return JandexTypes.jvm(type);
        }
        if (value instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(neutral(Objects.requireNonNull(item)));
            }
            return items;
        }
        return value;
    }

    private static Set<JvmModifier> modifiers(int flags) {
        Set<JvmModifier> modifiers = EnumSet.noneOf(JvmModifier.class);
        if ((flags & Opcodes.ACC_PUBLIC) != 0) {
            modifiers.add(JvmModifier.PUBLIC);
        }
        if ((flags & Opcodes.ACC_PROTECTED) != 0) {
            modifiers.add(JvmModifier.PROTECTED);
        }
        if ((flags & Opcodes.ACC_PRIVATE) != 0) {
            modifiers.add(JvmModifier.PRIVATE);
        }
        if ((flags & Opcodes.ACC_STATIC) != 0) {
            modifiers.add(JvmModifier.STATIC);
        }
        if ((flags & Opcodes.ACC_ABSTRACT) != 0) {
            modifiers.add(JvmModifier.ABSTRACT);
        }
        if ((flags & Opcodes.ACC_FINAL) != 0) {
            modifiers.add(JvmModifier.FINAL);
        }
        if ((flags & Opcodes.ACC_SYNTHETIC) != 0) {
            modifiers.add(JvmModifier.SYNTHETIC);
        }
        if ((flags & Opcodes.ACC_BRIDGE) != 0) {
            modifiers.add(JvmModifier.BRIDGE);
        }
        return modifiers;
    }
}
