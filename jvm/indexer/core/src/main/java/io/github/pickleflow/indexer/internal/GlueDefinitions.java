package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Block;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.Policy;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.glue.rules.Reaches;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.LinkedHashSet;
import java.util.Set;

import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.DATA_TABLE;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.DATA_TABLE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.DOC_STRING;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.DOC_STRING_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.EXECUTION_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.GLUE_FILTER_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.LIFETIME_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.LIST_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.MIDDLEWARE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.OBJECT_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.STEP_ACTION_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.STRING_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.TAG_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.TAG_TYPE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.emitGlueList;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitGlueFilter;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitNullableString;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitNullableStringList;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitStepType;
import static io.github.pickleflow.indexer.internal.ValueConstants.emitTagType;

/**
 * Emits the glue a specification lists, each as the platform's definition of it: steps with their adapters, arounds,
 * observers, tags with their policy and configurer factories, and query-selected configurers.
 */
final class GlueDefinitions {

    private GlueDefinitions() {}

    static void emitStepAdapter(ClassWriter cw, String name, GlueStep<ClassInfo, MethodInfo> step) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(step.owner().name().toString()));
        int captureCount = step.conversions().size();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V", null, new String[]{"java/lang/Throwable"});
        mv.visitCode();

        StringBuilder baseDesc = new StringBuilder("(").append(LIFETIME_DESC);
        for (int i = 0; i < captureCount; i++) {
            baseDesc.append(STRING_DESC);
        }

        if (step.block() == Block.ANY) {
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

    static void emitStepDefinition(MethodVisitor mv, String specInternal, int index,
                                           GlueStep<ClassInfo, MethodInfo> step) {
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/StepDefinition");
        mv.visitInsn(Opcodes.DUP);
        emitStepType(mv, step.stepType());
        emitGlueFilter(mv, step.filter());
        emitNullableString(mv, Reaches.featurePackage(step.reach()));
        emitNullableStringList(mv, GlueQueries.docStringTypes(step));
        mv.visitInvokeDynamicInsn("run", "()" + STEP_ACTION_DESC, AsmTypes.LAMBDA_METAFACTORY,
                org.objectweb.asm.Type.getType("(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V"),
                new Handle(Opcodes.H_INVOKESTATIC, specInternal, "step_" + index,
                        "(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V", false),
                org.objectweb.asm.Type.getType("(" + LIFETIME_DESC + LIST_DESC + OBJECT_DESC + ")V"));
        Set<ClassInfo> glue = new LinkedHashSet<>();
        if (!step.staticMethod()) {
            glue.add(step.owner());
        }
        for (Converter<ClassInfo, MethodInfo> converter : GlueQueries.converters(step)) {
            if (!converter.staticMethod()) {
                glue.add(converter.owner());
            }
        }
        emitGlueList(mv, glue);
        mv.visitLdcInsn(AsmTypes.methodName(step.method()));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/StepDefinition", "<init>",
                "(Lio/github/pickleflow/gherkin/model/step/StepType;" + GLUE_FILTER_DESC + "Ljava/lang/String;"
                        + "Ljava/util/List;" + STEP_ACTION_DESC + "Ljava/util/List;Ljava/lang/String;)V", false);
    }

    static void emitAroundDefinition(MethodVisitor mv, Hook<ClassInfo, MethodInfo> around) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(around.owner().name().toString()));
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/AroundDefinition");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(around.owner().simpleName() + "." + around.method().name());
        mv.visitLdcInsn(around.scope());
        AsmTypes.emitInt(mv, around.order());
        emitGlueFilter(mv, around.filter());
        emitNullableString(mv, Reaches.featurePackage(around.reach()));
        if (around.scope().equals(GlueReader.RUN)) {
            mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, BytecodeBridgeWriter.hookField(around.bridgeMethod()),
                    MIDDLEWARE_DESC);
        } else {
            mv.visitInvokeDynamicInsn("execute", "()" + MIDDLEWARE_DESC, AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, around.bridgeMethod(),
                            "(" + EXECUTION_DESC + ")V", false),
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"));
        }
        emitGlueList(mv, around.staticMethod() ? Set.of() : Set.of(around.owner()));
        String phase = switch (around.phase()) {
            case AROUND -> "AROUND";
            case BEFORE -> "BEFORE";
            case AFTER -> "AFTER";
        };
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/platform/api/Around$Phase", phase,
                "Lio/github/pickleflow/platform/api/Around$Phase;");
        mv.visitLdcInsn(AsmTypes.methodName(around.method()));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/AroundDefinition", "<init>",
                "(Ljava/lang/String;Ljava/lang/String;I" + GLUE_FILTER_DESC + "Ljava/lang/String;"
                        + MIDDLEWARE_DESC + "Ljava/util/List;Lio/github/pickleflow/platform/api/Around$Phase;"
                        + "Ljava/lang/String;)V", false);
    }

    static void emitObserverDefinition(MethodVisitor mv, Observer<ClassInfo, MethodInfo> observer) {
        String bridgeInternal = AsmTypes.internalName(AsmTypes.bridgeBinaryName(observer.owner().name().toString()));
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/ObserverDefinition");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, observer.order());
        emitNullableString(mv, Reaches.featurePackage(observer.reach()));
        mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, BytecodeBridgeWriter.hookField(observer.bridgeMethod()),
                "Ljava/util/function/Function;");
        emitGlueList(mv, observer.staticMethod() ? Set.of() : Set.of(observer.owner()));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/ObserverDefinition", "<init>",
                "(ILjava/lang/String;Ljava/util/function/Function;Ljava/util/List;)V", false);
    }

    static void emitPolicyFactory(ClassWriter cw, String name, TagDeclaration<ClassInfo> tag) {
        Policy<ClassInfo> policy = tag.policy();
        if (policy == null) {
            return;
        }
        String middlewareInternal = AsmTypes.internalName(policy.middleware().name());
        String annInternal = AsmTypes.internalName(tag.declaration().name());
        String tagImplInternal = AsmTypes.internalName(AsmTypes.tagImplBinaryName(tag.declaration().name().toString()));
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + TAG_TYPE_DESC + TAG_DESC + ")" + MIDDLEWARE_DESC, null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, middlewareInternal);
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "io/github/pickleflow/gherkin/model/tag/TagValues", "values",
                "(" + TAG_TYPE_DESC + TAG_DESC + ")Ljava/util/Map;", false);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, tagImplInternal, "of", "(Ljava/util/Map;)L" + annInternal + ";", false);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, middlewareInternal, "<init>", "(L" + annInternal + ";)V", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    static void emitTagConfigurerFactory(ClassWriter cw, String name, TagDeclaration<ClassInfo> tag,
                                                 Configurer<ClassInfo> cfg) {
        String implInternal = AsmTypes.internalName(cfg.implementation().name());
        String annInternal = AsmTypes.internalName(tag.declaration().name());
        String tagImplInternal = AsmTypes.internalName(AsmTypes.tagImplBinaryName(tag.declaration().name().toString()));
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "(" + TAG_TYPE_DESC + TAG_DESC + ")Lio/github/pickleflow/platform/api/Configurer;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, implInternal);
        mv.visitInsn(Opcodes.DUP);
        if (cfg.takesTag()) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "io/github/pickleflow/gherkin/model/tag/TagValues", "values",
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

    static void emitTagDefinition(MethodVisitor mv, String specInternal, int idx, TagDeclaration<ClassInfo> tag) {
        emitTagType(mv, tag.type());
        mv.visitVarInsn(Opcodes.ASTORE, 2);

        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/TagDefinition");
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        if (tag.resource() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            TagDefinition.Resource r = tag.resource();
            mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/TagDefinition$Resource");
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(r.name());
            mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/platform/api/Lock$Access", r.access().name(),
                    "Lio/github/pickleflow/platform/api/Lock$Access;");
            mv.visitLdcInsn(r.accessAttribute());
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/TagDefinition$Resource", "<init>",
                    "(Ljava/lang/String;Lio/github/pickleflow/platform/api/Lock$Access;Ljava/lang/String;)V", false);
        }
        if (tag.pool() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            TagDefinition.Pool p = tag.pool();
            mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/TagDefinition$Pool");
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(p.name());
            AsmTypes.emitInt(mv, p.size());
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/TagDefinition$Pool", "<init>",
                    "(Ljava/lang/String;I)V", false);
        }
        if (tag.policy() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            Policy<ClassInfo> policy = tag.policy();
            mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/TagDefinition$Policy");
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
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/TagDefinition$Policy", "<init>",
                    "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Function;)V", false);
        }
        if (tag.configurers().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, tag.configurers().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/github/pickleflow/platform/api/TagDefinition$ConfigurerBinding");
            for (int c = 0; c < tag.configurers().size(); c++) {
                Configurer<ClassInfo> cfg = tag.configurers().get(c);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, c);
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/TagDefinition$ConfigurerBinding");
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, cfg.order());
                emitGlueFilter(mv, cfg.filter());
                mv.visitVarInsn(Opcodes.ALOAD, 2);
                mv.visitInvokeDynamicInsn("apply", "(" + TAG_TYPE_DESC + ")Ljava/util/function/Function;",
                        AsmTypes.LAMBDA_METAFACTORY,
                        org.objectweb.asm.Type.getType("(Ljava/lang/Object;)Ljava/lang/Object;"),
                        new Handle(Opcodes.H_INVOKESTATIC, specInternal, "tagCfg_" + idx + "_" + c,
                                "(" + TAG_TYPE_DESC + TAG_DESC + ")Lio/github/pickleflow/platform/api/Configurer;", false),
                        org.objectweb.asm.Type.getType("(" + TAG_DESC + ")Lio/github/pickleflow/platform/api/Configurer;"));
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL,
                        "io/github/pickleflow/platform/api/TagDefinition$ConfigurerBinding", "<init>",
                        "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Function;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/TagDefinition", "<init>",
                "(" + TAG_TYPE_DESC + "Lio/github/pickleflow/platform/api/TagDefinition$Resource;"
                        + "Lio/github/pickleflow/platform/api/TagDefinition$Pool;"
                        + "Lio/github/pickleflow/platform/api/TagDefinition$Policy;Ljava/util/List;)V", false);
    }

    static void emitQueryConfigurerSupplier(ClassWriter cw, String specInternal, String name,
                                                    Configurer<ClassInfo> cfg) {
        String implInternal = AsmTypes.internalName(cfg.implementation().name());
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                "()Lio/github/pickleflow/platform/api/Configurer;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, implInternal);
        mv.visitInsn(Opcodes.DUP);
        ClassInfo subject = cfg.subject();
        if (subject == null) {
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", "()V", false);
        } else {
            // by name, through the specification's loader: a class literal would need the subject to be public
            mv.visitLdcInsn(subject.name().toString());
            mv.visitInsn(Opcodes.ICONST_0);
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(specInternal));
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getClassLoader",
                    "()Ljava/lang/ClassLoader;", false);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Class", "forName",
                    "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", "(Ljava/lang/Class;)V", false);
        }
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    static void emitConfigurerDefinition(MethodVisitor mv, String specInternal, int idx,
                                                 Configurer<ClassInfo> cfg) {
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/ConfigurerDefinition");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, cfg.order());
        emitGlueFilter(mv, cfg.filter());
        mv.visitInvokeDynamicInsn("get", "()Ljava/util/function/Supplier;", AsmTypes.LAMBDA_METAFACTORY,
                org.objectweb.asm.Type.getType("()Ljava/lang/Object;"),
                new Handle(Opcodes.H_INVOKESTATIC, specInternal, "cfg_" + idx,
                        "()Lio/github/pickleflow/platform/api/Configurer;", false),
                org.objectweb.asm.Type.getType("()Lio/github/pickleflow/platform/api/Configurer;"));
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/ConfigurerDefinition", "<init>",
                "(I" + GLUE_FILTER_DESC + "Ljava/util/function/Supplier;)V", false);
    }
}
