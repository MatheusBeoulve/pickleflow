package io.pickleflow.indexer;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.indexer.JandexGlueReader.Glue;
import io.pickleflow.indexer.JandexGlueReader.GlueAround;
import io.pickleflow.indexer.JandexGlueReader.GlueObserver;
import io.pickleflow.indexer.JandexGlueReader.GlueStep;
import io.pickleflow.indexer.JandexGlueReader.TagDeclaration;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.TagDefinition;
import org.jboss.jandex.ClassInfo;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Emits {@code pickleflow.specification.s<hash>.SpecificationTest.class} implementing
 * {@link io.pickleflow.platform.api.ExecutableSpecification} directly via ASM with chunked factory methods and
 * {@code invokedynamic} lambda bindings — zero JavaPoet, zero {@code javac} compilation pass.
 */
final class BytecodeSpecificationWriter {

    static final String PACKAGE = "pickleflow.specification";
    private static final int CHUNK_SIZE = 64;

    private static final String EXEC_SPEC = "io/pickleflow/platform/api/ExecutableSpecification";
    private static final String LIFETIME = "io/pickleflow/injection/api/Lifetime";
    private static final String LIFETIME_DESC = "L" + LIFETIME + ";";
    private static final String EXECUTION_DESC = "Lio/pickleflow/platform/api/Execution;";
    private static final String MIDDLEWARE_DESC = "Lio/pickleflow/platform/api/Middleware;";
    private static final String STEP_ACTION_DESC = "Lio/pickleflow/platform/api/StepAction;";
    private static final String DATA_TABLE = "io/pickleflow/gherkin/model/DataTable";
    private static final String DATA_TABLE_DESC = "L" + DATA_TABLE + ";";
    private static final String DOC_STRING = "io/pickleflow/gherkin/model/DocString";
    private static final String DOC_STRING_DESC = "L" + DOC_STRING + ";";
    private static final String STRING_DESC = "Ljava/lang/String;";
    private static final String OBJECT_DESC = "Ljava/lang/Object;";
    private static final String LIST_DESC = "Ljava/util/List;";
    private static final String TAG = "io/pickleflow/gherkin/model/Tag";
    private static final String TAG_DESC = "L" + TAG + ";";
    private static final String TAG_TYPE = "io/pickleflow/gherkin/model/tag/TagType";
    private static final String TAG_TYPE_DESC = "L" + TAG_TYPE + ";";
    private static final String GLUE_FILTER = "io/pickleflow/platform/api/GlueFilter";
    private static final String GLUE_FILTER_DESC = "L" + GLUE_FILTER + ";";

    private BytecodeSpecificationWriter() {}

    static String className(String project, List<FeatureLocation> locations) {
        StringBuilder key = new StringBuilder(project);
        List<String> paths = new ArrayList<>(locations.size());
        for (FeatureLocation loc : locations) {
            paths.add(switch (loc) {
                case FeatureLocation.Classpath cp -> "cp:" + cp.directory() + ":" + String.join(",", cp.files());
                case FeatureLocation.Directory d -> "dir:" + d.directory();
                case FeatureLocation.Read r -> "read:" + r.path();
            });
        }
        paths.sort(String::compareTo);
        for (String path : paths) {
            key.append('\n').append(path);
        }
        return PACKAGE + ".s" + hash(key.toString()) + ".SpecificationTest";
    }

    static byte[] write(String binaryName, List<FeatureLocation> locations, Glue glue, BytecodeTagWriter tags) {
        String internal = AsmTypes.internalName(binaryName);
        ClassWriter cw = AsmTypes.frameWriter();
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                internal, null, "java/lang/Object", new String[]{EXEC_SPEC});

        // Public no-arg constructor for ServiceLoader
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        emitChunked(cw, internal, "features", locations.size(), (mv, idx) -> emitFeatureLocation(mv, locations.get(idx)));

        List<GlueStep> steps = glue.steps();
        for (int i = 0; i < steps.size(); i++) {
            emitStepAdapter(cw, "step_" + i, steps.get(i));
        }
        emitChunked(cw, internal, "steps", steps.size(), (mv, idx) -> emitStepDefinition(mv, internal, idx, steps.get(idx)));

        List<JandexGlueReader.Converter> paramTypes = new ArrayList<>();
        for (JandexGlueReader.Converter converter : glue.converters()) {
            if (converter.kind() == JandexGlueReader.ConverterKind.PARAMETER_TYPE && converter.parameterType() != null) {
                paramTypes.add(converter);
            }
        }
        emitChunked(cw, internal, "parameterTypes", paramTypes.size(), (mv, idx) -> {
            JandexGlueReader.Converter c = paramTypes.get(idx);
            mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/ParameterTypeDefinition");
            mv.visitInsn(Opcodes.DUP);
            emitParameterTypeSchema(mv, Objects.requireNonNull(c.parameterType()));
            emitNullableString(mv, c.reach().featurePackage());
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/ParameterTypeDefinition", "<init>",
                    "(Lio/pickleflow/gherkin/model/step/ParameterTypeSchema;Ljava/lang/String;)V", false);
        });

        List<GlueAround> arounds = glue.arounds();
        emitChunked(cw, internal, "arounds", arounds.size(), (mv, idx) -> emitAroundDefinition(mv, arounds.get(idx)));

        List<GlueObserver> observers = glue.observers();
        emitChunked(cw, internal, "observers", observers.size(),
                (mv, idx) -> emitObserverDefinition(mv, observers.get(idx)));

        List<TagDeclaration> tagList = glue.tags();
        for (int i = 0; i < tagList.size(); i++) {
            TagDeclaration tag = tagList.get(i);
            if (tag.policy() != null) {
                tags.need(tag.info().name());
                emitPolicyFactory(cw, "policy_" + i, tag);
            }
            for (int c = 0; c < tag.configurers().size(); c++) {
                JandexGlueReader.Configurer cfg = tag.configurers().get(c);
                if (cfg.takesTag()) {
                    tags.need(tag.info().name());
                }
                emitTagConfigurerFactory(cw, "tagCfg_" + i + "_" + c, tag, cfg);
            }
        }
        emitChunked(cw, internal, "tags", tagList.size(),
                (mv, idx) -> emitTagDefinition(mv, internal, idx, tagList.get(idx)));

        List<JandexGlueReader.Configurer> configurers = glue.configurers();
        for (int i = 0; i < configurers.size(); i++) {
            emitQueryConfigurerSupplier(cw, "cfg_" + i, configurers.get(i));
        }
        emitChunked(cw, internal, "configurers", configurers.size(),
                (mv, idx) -> emitConfigurerDefinition(mv, internal, idx, configurers.get(idx)));

        cw.visitEnd();
        return cw.toByteArray();
    }

    @FunctionalInterface
    private interface ItemEmitter {
        void emit(MethodVisitor mv, int index);
    }

    private static void emitChunked(ClassWriter cw, String internal, String name, int count, ItemEmitter emitter) {
        if (count == 0) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, name, "()Ljava/util/List;", null, null);
            mv.visitCode();
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            return;
        }
        if (count <= CHUNK_SIZE) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, name, "()Ljava/util/List;", null, null);
            mv.visitCode();
            emitArrayList(mv, 0, count, emitter);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "copyOf",
                    "(Ljava/util/Collection;)Ljava/util/List;", true);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            return;
        }
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, name, "()Ljava/util/List;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, count);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "(I)V", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        for (int start = 0; start < count; start += CHUNK_SIZE) {
            int end = Math.min(start + CHUNK_SIZE, count);
            String chunk = name + "_" + (start / CHUNK_SIZE);
            MethodVisitor cm = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, chunk,
                    "()Ljava/util/List;", null, null);
            cm.visitCode();
            emitArrayList(cm, start, end, emitter);
            cm.visitInsn(Opcodes.ARETURN);
            cm.visitMaxs(0, 0);
            cm.visitEnd();

            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, internal, chunk, "()Ljava/util/List;", false);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "addAll",
                    "(Ljava/util/Collection;)Z", true);
            mv.visitInsn(Opcodes.POP);
        }
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "copyOf",
                "(Ljava/util/Collection;)Ljava/util/List;", true);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitArrayList(MethodVisitor mv, int start, int end, ItemEmitter emitter) {
        mv.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, end - start);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "(I)V", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        for (int i = start; i < end; i++) {
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            emitter.emit(mv, i);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "add", "(Ljava/lang/Object;)Z", true);
            mv.visitInsn(Opcodes.POP);
        }
        mv.visitVarInsn(Opcodes.ALOAD, 1);
    }

    private static void emitStepAdapter(ClassWriter cw, String name, GlueStep step) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(step.owner().name().toString()));
        int captureCount = step.conversions().size();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V", null, new String[]{"java/lang/Throwable"});
        mv.visitCode();

        StringBuilder baseDesc = new StringBuilder("(").append(LIFETIME_DESC);
        for (int i = 0; i < captureCount; i++) {
            baseDesc.append(STRING_DESC);
        }

        if (step.block() == JandexGlueReader.Block.ANY) {
            Label notTable = new Label();
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitTypeInsn(Opcodes.INSTANCEOF, DATA_TABLE);
            mv.visitJumpInsn(Opcodes.IFEQ, notTable);
            emitLoadCaptures(mv, captureCount);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitTypeInsn(Opcodes.CHECKCAST, DATA_TABLE);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, step.bridgeMethod(),
                    baseDesc + DATA_TABLE_DESC + ")V", false);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitLabel(notTable);
            emitLoadCaptures(mv, captureCount);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitTypeInsn(Opcodes.CHECKCAST, DOC_STRING);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, step.bridgeMethod(),
                    baseDesc + DOC_STRING_DESC + ")V", false);
            mv.visitInsn(Opcodes.RETURN);
        } else {
            emitLoadCaptures(mv, captureCount);
            switch (step.block()) {
                case NONE -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, step.bridgeMethod(),
                        baseDesc + ")V", false);
                case DATA_TABLE -> {
                    mv.visitVarInsn(Opcodes.ALOAD, 2);
                    mv.visitTypeInsn(Opcodes.CHECKCAST, DATA_TABLE);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, step.bridgeMethod(),
                            baseDesc + DATA_TABLE_DESC + ")V", false);
                }
                case DOC_STRING -> {
                    mv.visitVarInsn(Opcodes.ALOAD, 2);
                    mv.visitTypeInsn(Opcodes.CHECKCAST, DOC_STRING);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, step.bridgeMethod(),
                            baseDesc + DOC_STRING_DESC + ")V", false);
                }
                case ANY -> throw new AssertionError();
            }
            mv.visitInsn(Opcodes.RETURN);
        }
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitLoadCaptures(MethodVisitor mv, int captureCount) {
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        for (int i = 0; i < captureCount; i++) {
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            AsmTypes.emitInt(mv, i);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true);
            mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/String");
        }
    }

    private static void emitStepDefinition(MethodVisitor mv, String specInternal, int index, GlueStep step) {
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/StepDefinition");
        mv.visitInsn(Opcodes.DUP);
        emitStepType(mv, step.stepType());
        emitGlueFilter(mv, step.filter());
        emitNullableString(mv, step.reach().featurePackage());
        emitNullableStringList(mv, step.docStringTypes());
        mv.visitInvokeDynamicInsn("run", "()" + STEP_ACTION_DESC, AsmTypes.LAMBDA_METAFACTORY,
                org.objectweb.asm.Type.getType("(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V"),
                new Handle(Opcodes.H_INVOKESTATIC, specInternal, "step_" + index,
                        "(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V", false),
                org.objectweb.asm.Type.getType("(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V"));
        Set<ClassInfo> glue = new LinkedHashSet<>();
        if (!step.isStatic()) {
            glue.add(step.owner());
        }
        for (JandexGlueReader.Converter converter : step.converters()) {
            if (!converter.isStatic()) {
                glue.add(converter.owner());
            }
        }
        emitGlueList(mv, glue);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/StepDefinition", "<init>",
                "(Lio/pickleflow/gherkin/model/step/StepType;" + GLUE_FILTER_DESC + "Ljava/lang/String;"
                        + "Ljava/util/List;" + STEP_ACTION_DESC + "Ljava/util/List;)V", false);
    }

    private static void emitAroundDefinition(MethodVisitor mv, GlueAround around) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(around.owner().name().toString()));
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/AroundDefinition");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(around.displayName());
        mv.visitLdcInsn(around.scope());
        AsmTypes.emitInt(mv, around.order());
        emitGlueFilter(mv, around.filter());
        emitNullableString(mv, around.reach().featurePackage());
        if (around.scope().equals(JandexGlueReader.RUN)) {
            mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, BytecodeBridgeWriter.hookField(around.bridgeMethod()),
                    MIDDLEWARE_DESC);
        } else {
            mv.visitInvokeDynamicInsn("execute", "()" + MIDDLEWARE_DESC, AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, around.bridgeMethod(),
                            "(" + EXECUTION_DESC + ")V", false),
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"));
        }
        emitGlueList(mv, around.isStatic() ? Set.of() : Set.of(around.owner()));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/AroundDefinition", "<init>",
                "(Ljava/lang/String;Ljava/lang/String;I" + GLUE_FILTER_DESC + "Ljava/lang/String;"
                        + MIDDLEWARE_DESC + "Ljava/util/List;)V", false);
    }

    private static void emitObserverDefinition(MethodVisitor mv, GlueObserver observer) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(observer.owner().name().toString()));
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/ObserverDefinition");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, observer.order());
        emitNullableString(mv, observer.reach().featurePackage());
        mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, BytecodeBridgeWriter.hookField(observer.bridgeMethod()),
                "Ljava/util/function/Function;");
        emitGlueList(mv, observer.isStatic() ? Set.of() : Set.of(observer.owner()));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/ObserverDefinition", "<init>",
                "(ILjava/lang/String;Ljava/util/function/Function;Ljava/util/List;)V", false);
    }

    private static void emitPolicyFactory(ClassWriter cw, String name, TagDeclaration tag) {
        JandexGlueReader.Policy policy = tag.policy();
        if (policy == null) {
            return;
        }
        String middlewareInternal = AsmTypes.internalName(policy.middleware().name());
        String annInternal = AsmTypes.internalName(tag.info().name());
        String tagImplInternal = AsmTypes.internalName(AsmTypes.tagImplBinaryName(tag.info().name().toString()));
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + TAG_TYPE_DESC + TAG_DESC + ")" + MIDDLEWARE_DESC, null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, middlewareInternal);
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "io/pickleflow/gherkin/model/tag/TagValues", "values",
                "(" + TAG_TYPE_DESC + TAG_DESC + ")Ljava/util/Map;", false);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, tagImplInternal, "of", "(Ljava/util/Map;)L" + annInternal + ";", false);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, middlewareInternal, "<init>", "(L" + annInternal + ";)V", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitTagConfigurerFactory(ClassWriter cw, String name, TagDeclaration tag,
                                                 JandexGlueReader.Configurer cfg) {
        String implInternal = AsmTypes.internalName(cfg.implementation().name());
        String annInternal = AsmTypes.internalName(tag.info().name());
        String tagImplInternal = AsmTypes.internalName(AsmTypes.tagImplBinaryName(tag.info().name().toString()));
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + TAG_TYPE_DESC + TAG_DESC + ")Lio/pickleflow/platform/api/Configurer;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, implInternal);
        mv.visitInsn(Opcodes.DUP);
        if (cfg.takesTag()) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "io/pickleflow/gherkin/model/tag/TagValues", "values",
                    "(" + TAG_TYPE_DESC + TAG_DESC + ")Ljava/util/Map;", false);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, tagImplInternal, "of",
                    "(Ljava/util/Map;)L" + annInternal + ";", false);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", "(L" + annInternal + ";)V", false);
        } else {
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", "()V", false);
        }
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitTagDefinition(MethodVisitor mv, String specInternal, int idx, TagDeclaration tag) {
        emitTagType(mv, tag.type());
        mv.visitVarInsn(Opcodes.ASTORE, 2);

        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/TagDefinition");
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        if (tag.resource() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            TagDefinition.Resource r = tag.resource();
            mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/TagDefinition$Resource");
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(r.name());
            mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/platform/api/Lock$Access", r.access().name(),
                    "Lio/pickleflow/platform/api/Lock$Access;");
            mv.visitLdcInsn(r.accessAttribute());
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/TagDefinition$Resource", "<init>",
                    "(Ljava/lang/String;Lio/pickleflow/platform/api/Lock$Access;Ljava/lang/String;)V", false);
        }
        if (tag.pool() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            TagDefinition.Pool p = tag.pool();
            mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/TagDefinition$Pool");
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(p.name());
            AsmTypes.emitInt(mv, p.size());
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/TagDefinition$Pool", "<init>",
                    "(Ljava/lang/String;I)V", false);
        }
        if (tag.policy() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            JandexGlueReader.Policy policy = tag.policy();
            mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/TagDefinition$Policy");
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, policy.order());
            emitGlueFilter(mv, policy.filter());
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitInvokeDynamicInsn("apply", "(" + TAG_TYPE_DESC + ")Ljava/util/function/Function;",
                    AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(Ljava/lang/Object;)Ljava/lang/Object;"),
                    new Handle(Opcodes.H_INVOKESTATIC, specInternal, "policy_" + idx,
                            "(" + TAG_TYPE_DESC + TAG_DESC + ")" + MIDDLEWARE_DESC, false),
                    org.objectweb.asm.Type.getType("(" + TAG_DESC + ")" + MIDDLEWARE_DESC));
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/TagDefinition$Policy", "<init>",
                    "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Function;)V", false);
        }
        if (tag.configurers().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, tag.configurers().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/pickleflow/platform/api/TagDefinition$ConfigurerBinding");
            for (int c = 0; c < tag.configurers().size(); c++) {
                JandexGlueReader.Configurer cfg = tag.configurers().get(c);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, c);
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/TagDefinition$ConfigurerBinding");
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, cfg.order());
                emitGlueFilter(mv, cfg.filter());
                mv.visitVarInsn(Opcodes.ALOAD, 2);
                mv.visitInvokeDynamicInsn("apply", "(" + TAG_TYPE_DESC + ")Ljava/util/function/Function;",
                        AsmTypes.LAMBDA_METAFACTORY,
                        org.objectweb.asm.Type.getType("(Ljava/lang/Object;)Ljava/lang/Object;"),
                        new Handle(Opcodes.H_INVOKESTATIC, specInternal, "tagCfg_" + idx + "_" + c,
                                "(" + TAG_TYPE_DESC + TAG_DESC + ")Lio/pickleflow/platform/api/Configurer;", false),
                        org.objectweb.asm.Type.getType("(" + TAG_DESC + ")Lio/pickleflow/platform/api/Configurer;"));
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL,
                        "io/pickleflow/platform/api/TagDefinition$ConfigurerBinding", "<init>",
                        "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Function;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/TagDefinition", "<init>",
                "(" + TAG_TYPE_DESC + "Lio/pickleflow/platform/api/TagDefinition$Resource;"
                        + "Lio/pickleflow/platform/api/TagDefinition$Pool;"
                        + "Lio/pickleflow/platform/api/TagDefinition$Policy;Ljava/util/List;)V", false);
    }

    private static void emitQueryConfigurerSupplier(ClassWriter cw, String name, JandexGlueReader.Configurer cfg) {
        String implInternal = AsmTypes.internalName(cfg.implementation().name());
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "()Lio/pickleflow/platform/api/Configurer;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, implInternal);
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", "()V", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitConfigurerDefinition(MethodVisitor mv, String specInternal, int idx,
                                                 JandexGlueReader.Configurer cfg) {
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/ConfigurerDefinition");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, cfg.order());
        emitGlueFilter(mv, cfg.filter());
        mv.visitInvokeDynamicInsn("get", "()Ljava/util/function/Supplier;", AsmTypes.LAMBDA_METAFACTORY,
                org.objectweb.asm.Type.getType("()Ljava/lang/Object;"),
                new Handle(Opcodes.H_INVOKESTATIC, specInternal, "cfg_" + idx,
                        "()Lio/pickleflow/platform/api/Configurer;", false),
                org.objectweb.asm.Type.getType("()Lio/pickleflow/platform/api/Configurer;"));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/ConfigurerDefinition", "<init>",
                "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Supplier;)V", false);
    }

    private static void emitGlueList(MethodVisitor mv, Set<ClassInfo> glue) {
        if (glue.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        AsmTypes.emitInt(mv, glue.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
        int i = 0;
        for (ClassInfo owner : glue) {
            String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(owner.name().toString()));
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i++);
            mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, "GLUE", "Ljava/lang/Class;");
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "([Ljava/lang/Object;)Ljava/util/List;", true);
    }

    private static void emitFeatureLocation(MethodVisitor mv, FeatureLocation location) {
        switch (location) {
            case FeatureLocation.Classpath cp -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/FeatureLocation$Classpath");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(cp.directory());
                emitStringList(mv, cp.files());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/FeatureLocation$Classpath",
                        "<init>", "(Ljava/lang/String;Ljava/util/List;)V", false);
            }
            case FeatureLocation.Directory dir -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/FeatureLocation$Directory");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(dir.directory().toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/FeatureLocation$Directory",
                        "<init>", "(Ljava/net/URI;)V", false);
            }
            case FeatureLocation.Read read -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/FeatureLocation$Read");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(read.path());
                mv.visitLdcInsn(read.uri().toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
                emitModelValue(mv, read.features(), List.class);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/FeatureLocation$Read",
                        "<init>", "(Ljava/lang/String;Ljava/net/URI;Ljava/util/List;)V", false);
            }
        }
    }

    private static final ClassValue<RecordComponent[]> RECORD_COMPONENTS = new ClassValue<>() {
        @Override
        protected RecordComponent[] computeValue(Class<?> type) {
            return type.getRecordComponents();
        }
    };

    private static void emitModelValue(MethodVisitor mv, @Nullable Object value, Class<?> expectedType) {
        if (value == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
            return;
        }
        if (expectedType.isPrimitive()) {
            emitPrimitive(mv, value, expectedType);
            return;
        }
        switch (value) {
            case String text -> mv.visitLdcInsn(text);
            case Boolean bool -> {
                AsmTypes.emitInt(mv, bool ? 1 : 0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf",
                        "(Z)Ljava/lang/Boolean;", false);
            }
            case Integer number -> {
                AsmTypes.emitInt(mv, number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf",
                        "(I)Ljava/lang/Integer;", false);
            }
            case Long number -> {
                mv.visitLdcInsn(number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf",
                        "(J)Ljava/lang/Long;", false);
            }
            case Short number -> {
                AsmTypes.emitInt(mv, number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Short", "valueOf",
                        "(S)Ljava/lang/Short;", false);
            }
            case Byte number -> {
                AsmTypes.emitInt(mv, number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Byte", "valueOf",
                        "(B)Ljava/lang/Byte;", false);
            }
            case Float number -> {
                mv.visitLdcInsn(number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf",
                        "(F)Ljava/lang/Float;", false);
            }
            case Double number -> {
                mv.visitLdcInsn(number);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf",
                        "(D)Ljava/lang/Double;", false);
            }
            case Character character -> {
                AsmTypes.emitInt(mv, character);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Character", "valueOf",
                        "(C)Ljava/lang/Character;", false);
            }
            case BigDecimal number -> {
                mv.visitTypeInsn(Opcodes.NEW, "java/math/BigDecimal");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(number.toString());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/math/BigDecimal", "<init>",
                        "(Ljava/lang/String;)V", false);
            }
            case BigInteger number -> {
                mv.visitTypeInsn(Opcodes.NEW, "java/math/BigInteger");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(number.toString());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/math/BigInteger", "<init>",
                        "(Ljava/lang/String;)V", false);
            }
            case URI uri -> {
                mv.visitLdcInsn(uri.toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
            }
            case Enum<?> constant -> {
                String owner = org.objectweb.asm.Type.getInternalName(constant.getDeclaringClass());
                mv.visitFieldInsn(Opcodes.GETSTATIC, owner, constant.name(), "L" + owner + ";");
            }
            case List<?> list -> emitModelList(mv, list);
            case Map<?, ?> map -> emitModelMap(mv, map);
            case Record record -> emitModelRecord(mv, record);
            default -> throw new IllegalArgumentException(
                    "a value PickleFlow cannot write: " + value + " (" + value.getClass().getName() + ")");
        }
    }

    private static void emitPrimitive(MethodVisitor mv, Object value, Class<?> expectedType) {
        if (expectedType == boolean.class) {
            AsmTypes.emitInt(mv, (Boolean) value ? 1 : 0);
        } else if (expectedType == int.class) {
            AsmTypes.emitInt(mv, (Integer) value);
        } else if (expectedType == short.class) {
            AsmTypes.emitInt(mv, (Short) value);
        } else if (expectedType == byte.class) {
            AsmTypes.emitInt(mv, (Byte) value);
        } else if (expectedType == char.class) {
            AsmTypes.emitInt(mv, (Character) value);
        } else if (expectedType == long.class) {
            mv.visitLdcInsn(value);
        } else if (expectedType == float.class) {
            mv.visitLdcInsn(value);
        } else if (expectedType == double.class) {
            mv.visitLdcInsn(value);
        } else {
            throw new IllegalArgumentException("unsupported primitive: " + expectedType);
        }
    }

    private static void emitModelList(MethodVisitor mv, List<?> list) {
        if (list.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        boolean hasNull = false;
        for (Object item : list) {
            if (item == null) {
                hasNull = true;
                break;
            }
        }
        AsmTypes.emitInt(mv, list.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
        for (int i = 0; i < list.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            emitModelValue(mv, list.get(i), Object.class);
            mv.visitInsn(Opcodes.AASTORE);
        }
        if (hasNull) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "asList",
                    "([Ljava/lang/Object;)Ljava/util/List;", false);
        } else {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
    }

    private static void emitModelMap(MethodVisitor mv, Map<?, ?> map) {
        if (map.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "of", "()Ljava/util/Map;", true);
            return;
        }
        AsmTypes.emitInt(mv, map.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/util/Map$Entry");
        int i = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i++);
            emitModelValue(mv, entry.getKey(), Object.class);
            emitModelValue(mv, entry.getValue(), Object.class);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "entry",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map$Entry;", true);
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "ofEntries",
                "([Ljava/util/Map$Entry;)Ljava/util/Map;", true);
    }

    private static void emitModelRecord(MethodVisitor mv, Record record) {
        Class<?> type = Objects.requireNonNull(record.getClass());
        String internal = org.objectweb.asm.Type.getInternalName(type);
        RecordComponent[] components = RECORD_COMPONENTS.get(type);
        org.objectweb.asm.Type[] argTypes = new org.objectweb.asm.Type[components.length];
        mv.visitTypeInsn(Opcodes.NEW, internal);
        mv.visitInsn(Opcodes.DUP);
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            Class<?> componentType = component.getType();
            argTypes[i] = org.objectweb.asm.Type.getType(componentType);
            Object componentValue;
            try {
                componentValue = component.getAccessor().invoke(record);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalArgumentException("cannot read " + component.getName() + " of " + record, e);
            }
            emitModelValue(mv, componentValue, componentType);
            if (!componentType.isPrimitive() && componentValue != null && componentType != Object.class
                    && !componentType.isAssignableFrom(componentValue.getClass())) {
                mv.visitTypeInsn(Opcodes.CHECKCAST, org.objectweb.asm.Type.getInternalName(componentType));
            }
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, internal, "<init>",
                org.objectweb.asm.Type.getMethodDescriptor(org.objectweb.asm.Type.VOID_TYPE, argTypes), false);
    }

    private static void emitStepType(MethodVisitor mv, StepType step) {
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/step/StepType");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(step.id());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/step/StepType$Kind", step.kind().name(),
                "Lio/pickleflow/gherkin/model/step/StepType$Kind;");
        mv.visitLdcInsn(step.pattern());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/step/StepType$PatternKind",
                step.patternKind().name(), "Lio/pickleflow/gherkin/model/step/StepType$PatternKind;");
        if (step.parameters().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, step.parameters().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/pickleflow/gherkin/model/step/StepType$Parameter");
            for (int i = 0; i < step.parameters().size(); i++) {
                StepType.Parameter p = step.parameters().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/step/StepType$Parameter");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(p.name());
                mv.visitLdcInsn(p.type());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/step/StepType$Parameter",
                        "<init>", "(Ljava/lang/String;Ljava/lang/String;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/step/StepType$Argument",
                step.argument().name(), "Lio/pickleflow/gherkin/model/step/StepType$Argument;");
        mv.visitLdcInsn(step.description());
        mv.visitLdcInsn(step.deprecatedReason());
        mv.visitLdcInsn(step.where());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/step/StepType$TableHeader", "NONE",
                "Lio/pickleflow/gherkin/model/step/StepType$TableHeader;");
        emitSourceLocation(mv, step.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/step/StepType", "<init>",
                "(Ljava/lang/String;Lio/pickleflow/gherkin/model/step/StepType$Kind;Ljava/lang/String;"
                        + "Lio/pickleflow/gherkin/model/step/StepType$PatternKind;Ljava/util/List;"
                        + "Lio/pickleflow/gherkin/model/step/StepType$Argument;Ljava/lang/String;Ljava/lang/String;"
                        + "Ljava/lang/String;Lio/pickleflow/gherkin/model/step/StepType$TableHeader;"
                        + "Lio/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    private static void emitParameterTypeSchema(MethodVisitor mv, ParameterTypeSchema schema) {
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/step/ParameterTypeSchema");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(schema.placeholder());
        emitStringList(mv, schema.regexps());
        AsmTypes.emitInt(mv, schema.valueGroup());
        mv.visitLdcInsn(schema.escape());
        mv.visitLdcInsn(schema.type());
        mv.visitLdcInsn(schema.description());
        mv.visitLdcInsn(schema.example());
        emitSourceLocation(mv, schema.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/step/ParameterTypeSchema", "<init>",
                "(Ljava/lang/String;Ljava/util/List;ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;"
                        + "Ljava/lang/String;Lio/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    private static void emitGlueFilter(MethodVisitor mv, GlueFilter filter) {
        if (filter.equals(GlueFilter.NONE)) {
            mv.visitFieldInsn(Opcodes.GETSTATIC, GLUE_FILTER, "NONE", GLUE_FILTER_DESC);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, GLUE_FILTER);
        mv.visitInsn(Opcodes.DUP);
        emitStringList(mv, filter.queries());
        if (filter.conditions().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, filter.conditions().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/pickleflow/platform/api/GlueFilter$TagCondition");
            for (int i = 0; i < filter.conditions().size(); i++) {
                GlueFilter.TagCondition c = filter.conditions().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/platform/api/GlueFilter$TagCondition");
                mv.visitInsn(Opcodes.DUP);
                emitTagType(mv, c.type());
                emitObjectMap(mv, c.attributes());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/platform/api/GlueFilter$TagCondition",
                        "<init>", "(" + TAG_TYPE_DESC + "Ljava/util/Map;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, GLUE_FILTER, "<init>", "(Ljava/util/List;Ljava/util/List;)V", false);
    }

    private static void emitTagType(MethodVisitor mv, TagType tagType) {
        mv.visitTypeInsn(Opcodes.NEW, TAG_TYPE);
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(tagType.id());
        mv.visitLdcInsn(tagType.name());
        emitStringList(mv, tagType.aliases());
        mv.visitLdcInsn(tagType.description());
        emitMetaTargetList(mv, tagType.targets());
        mv.visitInsn(tagType.repeatable() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        mv.visitLdcInsn(tagType.deprecatedReason());
        if (tagType.attributes().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, tagType.attributes().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/pickleflow/gherkin/model/tag/TagAttribute");
            for (int i = 0; i < tagType.attributes().size(); i++) {
                TagAttribute attr = tagType.attributes().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/tag/TagAttribute");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(attr.name());
                emitAttributeType(mv, attr.type());
                emitObject(mv, attr.defaultValue());
                emitStringList(mv, attr.aliases());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/tag/TagAttribute", "<init>",
                        "(Ljava/lang/String;Lio/pickleflow/gherkin/model/tag/AttributeType;Ljava/lang/Object;"
                                + "Ljava/util/List;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        emitMetaTargetList(mv, tagType.required());
        emitSourceLocation(mv, tagType.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, TAG_TYPE, "<init>",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/util/List;Ljava/lang/String;Ljava/util/List;Z"
                        + "Ljava/lang/String;Ljava/util/List;Ljava/util/List;"
                        + "Lio/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    private static void emitMetaTargetList(MethodVisitor mv, List<MetaTarget> targets) {
        if (targets.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        AsmTypes.emitInt(mv, targets.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/pickleflow/gherkin/model/tag/MetaTarget");
        for (int i = 0; i < targets.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/tag/MetaTarget",
                    targets.get(i).name(), "Lio/pickleflow/gherkin/model/tag/MetaTarget;");
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "([Ljava/lang/Object;)Ljava/util/List;", true);
    }

    private static void emitAttributeType(MethodVisitor mv, AttributeType attrType) {
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/tag/AttributeType");
        mv.visitInsn(Opcodes.DUP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/pickleflow/gherkin/model/tag/AttributeType$Kind",
                attrType.kind().name(), "Lio/pickleflow/gherkin/model/tag/AttributeType$Kind;");
        mv.visitInsn(attrType.array() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        mv.visitLdcInsn(attrType.name());
        emitStringList(mv, attrType.constants());
        if (attrType.nested() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            emitTagType(mv, attrType.nested());
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/tag/AttributeType", "<init>",
                "(Lio/pickleflow/gherkin/model/tag/AttributeType$Kind;ZLjava/lang/String;Ljava/util/List;"
                        + TAG_TYPE_DESC + ")V", false);
    }

    private static void emitSourceLocation(MethodVisitor mv, @Nullable SourceLocation loc) {
        if (loc == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
            return;
        }
        Location at = loc.at();
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/SourceLocation");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(loc.uri());
        mv.visitTypeInsn(Opcodes.NEW, "io/pickleflow/gherkin/model/Location");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, at.line());
        AsmTypes.emitInt(mv, at.column());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/Location", "<init>", "(II)V", false);
        mv.visitLdcInsn(loc.symbol());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/pickleflow/gherkin/model/SourceLocation", "<init>",
                "(Ljava/lang/String;Lio/pickleflow/gherkin/model/Location;Ljava/lang/String;)V", false);
    }

    private static void emitNullableString(MethodVisitor mv, @Nullable String value) {
        if (value == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            mv.visitLdcInsn(value);
        }
    }

    private static void emitNullableStringList(MethodVisitor mv, @Nullable List<String> list) {
        if (list == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            emitStringList(mv, list);
        }
    }

    private static void emitStringList(MethodVisitor mv, List<String> list) {
        if (list.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        AsmTypes.emitInt(mv, list.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/String");
        for (int i = 0; i < list.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            mv.visitLdcInsn(list.get(i));
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "([Ljava/lang/Object;)Ljava/util/List;", true);
    }

    private static void emitObjectMap(MethodVisitor mv, Map<?, ?> map) {
        if (map.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "of", "()Ljava/util/Map;", true);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, "java/util/LinkedHashMap");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/LinkedHashMap", "<init>", "()V", false);
        map.forEach((k, v) -> {
            mv.visitInsn(Opcodes.DUP);
            emitObject(mv, k);
            emitObject(mv, v);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "put",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true);
            mv.visitInsn(Opcodes.POP);
        });
    }

    private static void emitObject(MethodVisitor mv, @Nullable Object value) {
        switch (value) {
            case null -> mv.visitInsn(Opcodes.ACONST_NULL);
            case String text -> mv.visitLdcInsn(text);
            case Boolean flag -> {
                mv.visitInsn(flag ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf",
                        "(Z)Ljava/lang/Boolean;", false);
            }
            case Integer num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf",
                        "(I)Ljava/lang/Integer;", false);
            }
            case Long num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
            }
            case Double num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf",
                        "(D)Ljava/lang/Double;", false);
            }
            case Float num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf", "(F)Ljava/lang/Float;", false);
            }
            case List<?> list -> {
                if (list.isEmpty()) {
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
                    return;
                }
                AsmTypes.emitInt(mv, list.size());
                mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
                for (int i = 0; i < list.size(); i++) {
                    mv.visitInsn(Opcodes.DUP);
                    AsmTypes.emitInt(mv, i);
                    emitObject(mv, list.get(i));
                    mv.visitInsn(Opcodes.AASTORE);
                }
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "asList",
                        "([Ljava/lang/Object;)Ljava/util/List;", false);
            }
            case Map<?, ?> map -> emitObjectMap(mv, map);
            default -> mv.visitLdcInsn(String.valueOf(value));
        }
    }

    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is in every Java runtime", e);
        }
    }
}
