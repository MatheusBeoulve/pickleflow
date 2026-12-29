package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.Reaches;
import io.github.pickleflow.platform.api.FeatureLocation;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitAroundDefinition;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitConfigurerDefinition;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitObserverDefinition;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitPolicyFactory;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitQueryConfigurerSupplier;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitStepAdapter;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitStepDefinition;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitTagConfigurerFactory;
import static io.github.pickleflow.indexer.internal.GlueDefinitions.emitTagDefinition;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitNullableString;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitParameterTypeSchema;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitStringList;

/**
 * Emits {@code pickleflow.specification.s<hash>.SpecificationTest.class} implementing
 * {@link io.github.pickleflow.platform.api.ExecutableSpecification} directly via ASM with chunked factory methods and
 * {@code invokedynamic} lambda bindings — zero JavaPoet, zero {@code javac} compilation pass.
 */
public final class BytecodeSpecificationWriter {

    static final String PACKAGE = "pickleflow.specification";
    static final int CHUNK_SIZE = 64;

    static final String EXEC_SPEC = "io/github/pickleflow/platform/api/ExecutableSpecification";
    static final String LIFETIME = "io/github/pickleflow/injection/api/Lifetime";
    static final String LIFETIME_DESC = "L" + LIFETIME + ";";
    static final String EXECUTION_DESC = "Lio/github/pickleflow/platform/api/Execution;";
    static final String MIDDLEWARE_DESC = "Lio/github/pickleflow/platform/api/Middleware;";
    static final String STEP_ACTION_DESC = "Lio/github/pickleflow/platform/api/StepAction;";
    static final String DATA_TABLE = "io/github/pickleflow/gherkin/model/DataTable";
    static final String DATA_TABLE_DESC = "L" + DATA_TABLE + ";";
    static final String DOC_STRING = "io/github/pickleflow/gherkin/model/DocString";
    static final String DOC_STRING_DESC = "L" + DOC_STRING + ";";
    static final String STRING_DESC = "Ljava/lang/String;";
    static final String OBJECT_DESC = "Ljava/lang/Object;";
    static final String LIST_DESC = "Ljava/util/List;";
    static final String TAG = "io/github/pickleflow/gherkin/model/Tag";
    static final String TAG_DESC = "L" + TAG + ";";
    static final String TAG_TYPE = "io/github/pickleflow/gherkin/model/tag/TagType";
    static final String TAG_TYPE_DESC = "L" + TAG_TYPE + ";";
    static final String GLUE_FILTER = "io/github/pickleflow/platform/api/GlueFilter";
    static final String GLUE_FILTER_DESC = "L" + GLUE_FILTER + ";";

    private BytecodeSpecificationWriter() {}

    public static String className(String project, List<FeatureLocation> locations) {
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

    public static byte[] write(String binaryName, List<FeatureLocation> locations, Glue<ClassInfo, MethodInfo> glue,
                        BytecodeTagWriter tags) {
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

        BytecodeModelWriter models = new BytecodeModelWriter(cw, internal);
        emitChunked(cw, internal, "features", locations.size(),
                (mv, idx) -> emitFeatureLocation(mv, locations.get(idx), models));

        List<GlueStep<ClassInfo, MethodInfo>> steps = glue.steps();
        for (int i = 0; i < steps.size(); i++) {
            emitStepAdapter(cw, "step_" + i, steps.get(i));
        }
        emitChunked(cw, internal, "steps", steps.size(), (mv, idx) -> emitStepDefinition(mv, internal, idx, steps.get(idx)));

        List<Converter<ClassInfo, MethodInfo>> paramTypes = new ArrayList<>();
        for (Converter<ClassInfo, MethodInfo> converter : glue.converters()) {
            if (converter.kind() == ConverterKind.PARAMETER_TYPE && converter.parameterType() != null) {
                paramTypes.add(converter);
            }
        }
        emitChunked(cw, internal, "parameterTypes", paramTypes.size(), (mv, idx) -> {
            Converter<ClassInfo, MethodInfo> c = paramTypes.get(idx);
            mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/ParameterTypeDefinition");
            mv.visitInsn(Opcodes.DUP);
            emitParameterTypeSchema(mv, Objects.requireNonNull(c.parameterType()));
            emitNullableString(mv, Reaches.featurePackage(c.reach()));
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/ParameterTypeDefinition", "<init>",
                    "(Lio/github/pickleflow/gherkin/model/step/ParameterTypeSchema;Ljava/lang/String;)V", false);
        });

        List<Hook<ClassInfo, MethodInfo>> arounds = glue.hooks();
        emitChunked(cw, internal, "arounds", arounds.size(), (mv, idx) -> emitAroundDefinition(mv, arounds.get(idx)));

        List<Observer<ClassInfo, MethodInfo>> observers = glue.observers();
        emitChunked(cw, internal, "observers", observers.size(),
                (mv, idx) -> emitObserverDefinition(mv, observers.get(idx)));

        List<TagDeclaration<ClassInfo>> tagList = glue.tags();
        for (int i = 0; i < tagList.size(); i++) {
            TagDeclaration<ClassInfo> tag = tagList.get(i);
            if (tag.policy() != null) {
                tags.need(tag.declaration().name());
                emitPolicyFactory(cw, "policy_" + i, tag);
            }
            for (int c = 0; c < tag.configurers().size(); c++) {
                Configurer<ClassInfo> cfg = tag.configurers().get(c);
                if (cfg.takesTag()) {
                    tags.need(tag.declaration().name());
                }
                emitTagConfigurerFactory(cw, "tagCfg_" + i + "_" + c, tag, cfg);
            }
        }
        emitChunked(cw, internal, "tags", tagList.size(),
                (mv, idx) -> emitTagDefinition(mv, internal, idx, tagList.get(idx)));

        List<Configurer<ClassInfo>> configurers = glue.configurers();
        for (int i = 0; i < configurers.size(); i++) {
            emitQueryConfigurerSupplier(cw, internal, "cfg_" + i, configurers.get(i));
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

    static void emitGlueList(MethodVisitor mv, Set<ClassInfo> glue) {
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

    private static void emitFeatureLocation(MethodVisitor mv, FeatureLocation location, BytecodeModelWriter models) {
        switch (location) {
            case FeatureLocation.Classpath cp -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/FeatureLocation$Classpath");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(cp.directory());
                emitStringList(mv, cp.files());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/FeatureLocation$Classpath",
                        "<init>", "(Ljava/lang/String;Ljava/util/List;)V", false);
            }
            case FeatureLocation.Directory dir -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/FeatureLocation$Directory");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(dir.directory().toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/FeatureLocation$Directory",
                        "<init>", "(Ljava/net/URI;)V", false);
            }
            case FeatureLocation.Read read -> {
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/FeatureLocation$Read");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(read.path());
                mv.visitLdcInsn(read.uri().toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
                models.emit(mv, read.features(), List.class);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/FeatureLocation$Read",
                        "<init>", "(Ljava/lang/String;Ljava/net/URI;Ljava/util/List;)V", false);
            }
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
