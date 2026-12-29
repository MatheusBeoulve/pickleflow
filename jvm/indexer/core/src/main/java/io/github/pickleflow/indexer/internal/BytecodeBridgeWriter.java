package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.GlueReader;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static io.github.pickleflow.indexer.internal.ConverterBridges.emitConverter;
import static io.github.pickleflow.indexer.internal.HookBridges.emitAround;
import static io.github.pickleflow.indexer.internal.HookBridges.emitObserver;
import static io.github.pickleflow.indexer.internal.StepBridges.emitStep;

/**
 * Emits {@code <Glue>__PickleFlow.class} static forwarder bytecode directly via ASM, supporting Java, Kotlin, Groovy,
 * and Scala glue classes (including package-private classes and methods) with zero reflection and no second
 * {@code javac} pass.
 */
public final class BytecodeBridgeWriter {

    static final String LIFETIME = "io/github/pickleflow/injection/api/Lifetime";
    static final String LIFETIME_DESC = "L" + LIFETIME + ";";
    static final String EXECUTION = "io/github/pickleflow/platform/api/Execution";
    static final String EXECUTION_DESC = "L" + EXECUTION + ";";
    static final String MIDDLEWARE = "io/github/pickleflow/platform/api/Middleware";
    static final String MIDDLEWARE_DESC = "L" + MIDDLEWARE + ";";
    static final String EVENT = "io/github/pickleflow/platform/api/Event";
    static final String EVENT_DESC = "L" + EVENT + ";";
    static final String EVENT_LISTENER = "io/github/pickleflow/platform/api/EventListener";
    static final String EVENT_LISTENER_DESC = "L" + EVENT_LISTENER + ";";
    static final String DATA_TABLE = "io/github/pickleflow/gherkin/model/DataTable";
    static final String DATA_TABLE_DESC = "L" + DATA_TABLE + ";";
    static final String DOC_STRING = "io/github/pickleflow/gherkin/model/DocString";
    static final String STRING_DESC = "Ljava/lang/String;";
    static final String OBJECT_DESC = "Ljava/lang/Object;";
    static final String TYPE_DESC = "Ljava/lang/reflect/Type;";

    private BytecodeBridgeWriter() {}

    static String hookField(String bridgeMethod) {
        return "HOOK_" + bridgeMethod;
    }

    static String typesField(GlueStep<ClassInfo, MethodInfo> step) {
        return step.bridgeMethod().toUpperCase(Locale.ROOT) + "_TYPES";
    }

    static String patternField(String bridgeMethod) {
        return "PATTERN_" + bridgeMethod;
    }

    public static byte[] write(ClassInfo owner, List<GlueStep<ClassInfo, MethodInfo>> steps,
                        List<Converter<ClassInfo, MethodInfo>> converters,
                        List<Hook<ClassInfo, MethodInfo>> arounds, List<Observer<ClassInfo, MethodInfo>> observers,
                        JandexAnnotationModel.ClassBytesLookup lookup) {
        String ownerInternal = AsmTypes.internalName(owner.name());
        String bridgeBinary = AsmTypes.bridgeBinaryName(owner.name().toString());
        String bridgeInternal = AsmTypes.internalName(bridgeBinary);

        ClassWriter cw = AsmTypes.frameWriter();
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                bridgeInternal, null, "java/lang/Object", null);

        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "GLUE", "Ljava/lang/Class;", null, null).visitEnd();

        List<Converter<ClassInfo, MethodInfo>> multiGroupPatterns = new ArrayList<>();
        List<Hook<ClassInfo, MethodInfo>> runArounds = new ArrayList<>();
        List<GlueStep<ClassInfo, MethodInfo>> typedSteps = new ArrayList<>();

        for (Converter<ClassInfo, MethodInfo> converter : converters) {
            if (converter.kind() == ConverterKind.PARAMETER_TYPE
                    && converter.method().parametersCount() > 1) {
                cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        patternField(converter.bridgeMethod()), "Ljava/util/regex/Pattern;", null, null).visitEnd();
                multiGroupPatterns.add(converter);
            }
            emitConverter(cw, bridgeInternal, ownerInternal, converter, lookup);
        }
        for (Hook<ClassInfo, MethodInfo> around : arounds) {
            emitAround(cw, ownerInternal, around);
            if (around.scope().equals(GlueReader.RUN)) {
                cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        hookField(around.bridgeMethod()), MIDDLEWARE_DESC, null, null).visitEnd();
                runArounds.add(around);
            }
        }
        for (Observer<ClassInfo, MethodInfo> observer : observers) {
            emitObserver(cw, bridgeInternal, ownerInternal, observer);
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                    hookField(observer.bridgeMethod()), "Ljava/util/function/Function;", null, null).visitEnd();
        }
        for (GlueStep<ClassInfo, MethodInfo> step : steps) {
            if (GlueQueries.needsParameterTypes(step)) {
                cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        typesField(step), "[Ljava/lang/reflect/Type;", null, null).visitEnd();
                typedSteps.add(step);
            }
            switch (step.block()) {
                case NONE -> emitStep(cw, bridgeInternal, ownerInternal, step, null);
                case DATA_TABLE -> emitStep(cw, bridgeInternal, ownerInternal, step, DATA_TABLE);
                case DOC_STRING -> emitStep(cw, bridgeInternal, ownerInternal, step, DOC_STRING);
                case ANY -> {
                    emitStep(cw, bridgeInternal, ownerInternal, step, DATA_TABLE);
                    emitStep(cw, bridgeInternal, ownerInternal, step, DOC_STRING);
                }
            }
        }

        emitPrivateConstructor(cw);
        if (!typedSteps.isEmpty()) {
            emitParameterTypesHelper(cw);
        }
        emitClinit(cw, bridgeInternal, ownerInternal, multiGroupPatterns, runArounds, observers, typedSteps);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitPrivateConstructor(ClassWriter cw) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitClinit(ClassWriter cw, String bridgeInternal, String ownerInternal,
                                   List<Converter<ClassInfo, MethodInfo>> multiGroupPatterns,
                                   List<Hook<ClassInfo, MethodInfo>> runArounds,
                                   List<Observer<ClassInfo, MethodInfo>> observers,
                                   List<GlueStep<ClassInfo, MethodInfo>> typedSteps) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        mv.visitCode();
        mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
        mv.visitFieldInsn(Opcodes.PUTSTATIC, bridgeInternal, "GLUE", "Ljava/lang/Class;");

        for (Converter<ClassInfo, MethodInfo> converter : multiGroupPatterns) {
            String regexp = Objects.requireNonNull(converter.parameterType()).regexps().get(0);
            mv.visitLdcInsn(regexp);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/regex/Pattern", "compile",
                    "(Ljava/lang/String;)Ljava/util/regex/Pattern;", false);
            mv.visitFieldInsn(Opcodes.PUTSTATIC, bridgeInternal, patternField(converter.bridgeMethod()),
                    "Ljava/util/regex/Pattern;");
        }

        for (Hook<ClassInfo, MethodInfo> around : runArounds) {
            mv.visitInvokeDynamicInsn("execute", "()" + MIDDLEWARE_DESC, AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, around.bridgeMethod(),
                            "(" + EXECUTION_DESC + ")V", false),
                    org.objectweb.asm.Type.getType("(" + EXECUTION_DESC + ")V"));
            mv.visitFieldInsn(Opcodes.PUTSTATIC, bridgeInternal, hookField(around.bridgeMethod()), MIDDLEWARE_DESC);
        }

        for (Observer<ClassInfo, MethodInfo> observer : observers) {
            mv.visitInvokeDynamicInsn("apply", "()Ljava/util/function/Function;", AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(Ljava/lang/Object;)Ljava/lang/Object;"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, observer.bridgeMethod() + "_factory",
                            "(" + LIFETIME_DESC + ")" + EVENT_LISTENER_DESC, false),
                    org.objectweb.asm.Type.getType("(" + LIFETIME_DESC + ")" + EVENT_LISTENER_DESC));
            mv.visitFieldInsn(Opcodes.PUTSTATIC, bridgeInternal, hookField(observer.bridgeMethod()),
                    "Ljava/util/function/Function;");
        }

        for (GlueStep<ClassInfo, MethodInfo> step : typedSteps) {
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            mv.visitLdcInsn(step.method().name());
            List<Type> params = step.method().parameterTypes();
            AsmTypes.emitInt(mv, params.size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
            for (int i = 0; i < params.size(); i++) {
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                AsmTypes.emitClassLiteral(mv, params.get(i));
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, bridgeInternal, "parameterTypes",
                    "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)[Ljava/lang/reflect/Type;", false);
            mv.visitFieldInsn(Opcodes.PUTSTATIC, bridgeInternal, typesField(step), "[Ljava/lang/reflect/Type;");
        }

        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitParameterTypesHelper(ClassWriter cw) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "parameterTypes",
                "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)[Ljava/lang/reflect/Type;", null, null);
        mv.visitCode();
        Label start = new Label();
        Label end = new Label();
        Label handler = new Label();
        mv.visitTryCatchBlock(start, end, handler, "java/lang/NoSuchMethodException");
        mv.visitLabel(start);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredMethod",
                "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/reflect/Method", "getGenericParameterTypes",
                "()[Ljava/lang/reflect/Type;", false);
        mv.visitLabel(end);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitLabel(handler);
        mv.visitVarInsn(Opcodes.ASTORE, 3);
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ALOAD, 3);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalStateException", "<init>",
                "(Ljava/lang/Throwable;)V", false);
        mv.visitInsn(Opcodes.ATHROW);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    static String methodDescriptor(MethodInfo method) {
        StringBuilder desc = new StringBuilder("(");
        for (Type param : method.parameterTypes()) {
            desc.append(AsmTypes.descriptor(param));
        }
        return desc.append(')').append(AsmTypes.descriptor(method.returnType())).toString();
    }
}
