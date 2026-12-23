package io.github.pickleflow.indexer;

import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DataTableInput;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.HookParameter;
import io.github.pickleflow.glue.model.api.HookPhase;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.GlueReader;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Emits {@code <Glue>__PickleFlow.class} static forwarder bytecode directly via ASM, supporting Java, Kotlin, Groovy,
 * and Scala glue classes (including package-private classes and methods) with zero reflection and no second
 * {@code javac} pass.
 */
final class BytecodeBridgeWriter {

    private static final String LIFETIME = "io/github/pickleflow/injection/api/Lifetime";
    private static final String LIFETIME_DESC = "L" + LIFETIME + ";";
    private static final String EXECUTION = "io/github/pickleflow/platform/api/Execution";
    private static final String EXECUTION_DESC = "L" + EXECUTION + ";";
    private static final String MIDDLEWARE = "io/github/pickleflow/platform/api/Middleware";
    private static final String MIDDLEWARE_DESC = "L" + MIDDLEWARE + ";";
    private static final String EVENT = "io/github/pickleflow/platform/api/Event";
    private static final String EVENT_DESC = "L" + EVENT + ";";
    private static final String EVENT_LISTENER = "io/github/pickleflow/platform/api/EventListener";
    private static final String EVENT_LISTENER_DESC = "L" + EVENT_LISTENER + ";";
    private static final String DATA_TABLE = "io/github/pickleflow/gherkin/model/DataTable";
    private static final String DATA_TABLE_DESC = "L" + DATA_TABLE + ";";
    private static final String DOC_STRING = "io/github/pickleflow/gherkin/model/DocString";
    private static final String STRING_DESC = "Ljava/lang/String;";
    private static final String OBJECT_DESC = "Ljava/lang/Object;";
    private static final String TYPE_DESC = "Ljava/lang/reflect/Type;";

    private BytecodeBridgeWriter() {}

    static String hookField(String bridgeMethod) {
        return "HOOK_" + bridgeMethod;
    }

    private static String typesField(GlueStep<ClassInfo, MethodInfo> step) {
        return step.bridgeMethod().toUpperCase(Locale.ROOT) + "_TYPES";
    }

    private static String patternField(String bridgeMethod) {
        return "PATTERN_" + bridgeMethod;
    }

    static byte[] write(ClassInfo owner, List<GlueStep<ClassInfo, MethodInfo>> steps,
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

    private static void emitAround(ClassWriter cw, String ownerInternal, Hook<ClassInfo, MethodInfo> around) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, around.bridgeMethod(),
                "(" + EXECUTION_DESC + ")V", null, new String[]{"java/lang/Throwable"});
        mv.visitCode();
        switch (around.phase()) {
            case AROUND -> emitHookInvocation(mv, ownerInternal, around, -1);
            case BEFORE -> {
                emitHookInvocation(mv, ownerInternal, around, -1);
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, EXECUTION, "proceed", "()V", true);
            }
            case AFTER -> {
                boolean capturesFailure = around.parameter() instanceof HookParameter.Adapted adapted
                        && adapted.receivesFailure();
                if (capturesFailure) {
                    mv.visitInsn(Opcodes.ACONST_NULL);
                    mv.visitVarInsn(Opcodes.ASTORE, 1);
                    Label tryStart = new Label();
                    Label tryEnd = new Label();
                    Label catchBlock = new Label();
                    Label finallyBlock = new Label();
                    Label done = new Label();
                    mv.visitTryCatchBlock(tryStart, tryEnd, catchBlock, "java/lang/Throwable");
                    mv.visitTryCatchBlock(tryStart, tryEnd, finallyBlock, null);
                    mv.visitTryCatchBlock(catchBlock, finallyBlock, finallyBlock, null);

                    mv.visitLabel(tryStart);
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, EXECUTION, "proceed", "()V", true);
                    mv.visitLabel(tryEnd);
                    emitHookInvocation(mv, ownerInternal, around, 1);
                    mv.visitJumpInsn(Opcodes.GOTO, done);

                    mv.visitLabel(catchBlock);
                    mv.visitVarInsn(Opcodes.ASTORE, 2);
                    mv.visitVarInsn(Opcodes.ALOAD, 2);
                    mv.visitVarInsn(Opcodes.ASTORE, 1);
                    mv.visitVarInsn(Opcodes.ALOAD, 2);
                    mv.visitInsn(Opcodes.ATHROW);

                    mv.visitLabel(finallyBlock);
                    mv.visitVarInsn(Opcodes.ASTORE, 3);
                    emitHookInvocation(mv, ownerInternal, around, 1);
                    mv.visitVarInsn(Opcodes.ALOAD, 3);
                    mv.visitInsn(Opcodes.ATHROW);

                    mv.visitLabel(done);
                } else {
                    Label tryStart = new Label();
                    Label tryEnd = new Label();
                    Label finallyBlock = new Label();
                    Label done = new Label();
                    mv.visitTryCatchBlock(tryStart, tryEnd, finallyBlock, null);

                    mv.visitLabel(tryStart);
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, EXECUTION, "proceed", "()V", true);
                    mv.visitLabel(tryEnd);
                    emitHookInvocation(mv, ownerInternal, around, -1);
                    mv.visitJumpInsn(Opcodes.GOTO, done);

                    mv.visitLabel(finallyBlock);
                    mv.visitVarInsn(Opcodes.ASTORE, 1);
                    emitHookInvocation(mv, ownerInternal, around, -1);
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitInsn(Opcodes.ATHROW);

                    mv.visitLabel(done);
                }
            }
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitHookInvocation(MethodVisitor mv, String ownerInternal, Hook<ClassInfo, MethodInfo> around,
                                           int failureSlot) {
        MethodInfo method = around.method();
        String methodDesc = methodDescriptor(method);
        if (!around.staticMethod()) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, EXECUTION, "lifetime", "()" + LIFETIME_DESC, true);
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                    "(Ljava/lang/Class;)Ljava/lang/Object;", true);
            mv.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
        }
        if (around.phase() == HookPhase.AROUND) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
        } else {
            switch (around.parameter()) {
                case HookParameter.None ignored -> { }
                case HookParameter.ExecutionParameter ignored -> mv.visitVarInsn(Opcodes.ALOAD, 0);
                case HookParameter.Adapted adapted -> {
                    String adapterInternal = AsmTypes.internalName(adapted.adapterClass());
                    String paramDesc = AsmTypes.descriptor(method.parameterType(0));
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    if (adapted.receivesFailure() && failureSlot >= 0) {
                        mv.visitVarInsn(Opcodes.ALOAD, failureSlot);
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, adapterInternal, adapted.adapterMethod(),
                                "(" + EXECUTION_DESC + "Ljava/lang/Throwable;)" + paramDesc, false);
                    } else {
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, adapterInternal, adapted.adapterMethod(),
                                "(" + EXECUTION_DESC + ")" + paramDesc, false);
                    }
                }
            }
        }
        mv.visitMethodInsn(around.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                ownerInternal, method.name(), methodDesc, false);
        Type returnType = method.returnType();
        if (returnType.kind() != Type.Kind.VOID) {
            mv.visitInsn(AsmTypes.size(returnType) == 2 ? Opcodes.POP2 : Opcodes.POP);
        }
    }

    private static void emitObserver(ClassWriter cw, String bridgeInternal, String ownerInternal,
                                     Observer<ClassInfo, MethodInfo> observer) {
        String methodDesc = methodDescriptor(observer.method());
        String eventInternal = AsmTypes.erasedInternal(JandexTypes.jandex(observer.event()));
        boolean untyped = eventInternal.equals("java/lang/Object") || eventInternal.equals(EVENT);

        // Factory: Lifetime -> EventListener
        MethodVisitor fm = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                observer.bridgeMethod() + "_factory",
                "(" + LIFETIME_DESC + ")" + EVENT_LISTENER_DESC, null, null);
        fm.visitCode();
        if (observer.staticMethod()) {
            fm.visitInvokeDynamicInsn("on", "()" + EVENT_LISTENER_DESC, AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(" + EVENT_DESC + ")V"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, observer.bridgeMethod() + "_on",
                            "(" + EVENT_DESC + ")V", false),
                    org.objectweb.asm.Type.getType("(" + EVENT_DESC + ")V"));
        } else {
            fm.visitVarInsn(Opcodes.ALOAD, 0);
            fm.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            fm.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                    "(Ljava/lang/Class;)Ljava/lang/Object;", true);
            fm.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
            fm.visitInvokeDynamicInsn("on", "(L" + ownerInternal + ";)" + EVENT_LISTENER_DESC,
                    AsmTypes.LAMBDA_METAFACTORY,
                    org.objectweb.asm.Type.getType("(" + EVENT_DESC + ")V"),
                    new Handle(Opcodes.H_INVOKESTATIC, bridgeInternal, observer.bridgeMethod() + "_on",
                            "(L" + ownerInternal + ";" + EVENT_DESC + ")V", false),
                    org.objectweb.asm.Type.getType("(" + EVENT_DESC + ")V"));
        }
        fm.visitInsn(Opcodes.ARETURN);
        fm.visitMaxs(0, 0);
        fm.visitEnd();

        // Dispatch method: ([Owner,] Event) -> void
        String onDesc = observer.staticMethod() ? "(" + EVENT_DESC + ")V"
                : "(L" + ownerInternal + ";" + EVENT_DESC + ")V";
        MethodVisitor om = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                observer.bridgeMethod() + "_on", onDesc, null, null);
        om.visitCode();
        int eventSlot = observer.staticMethod() ? 0 : 1;
        Label tryStart = new Label();
        Label tryEnd = new Label();
        Label rethrow = new Label();
        Label wrap = new Label();
        Label done = new Label();
        om.visitTryCatchBlock(tryStart, tryEnd, rethrow, "java/lang/RuntimeException");
        om.visitTryCatchBlock(tryStart, tryEnd, rethrow, "java/lang/Error");
        om.visitTryCatchBlock(tryStart, tryEnd, wrap, "java/lang/Throwable");

        om.visitLabel(tryStart);
        if (untyped) {
            if (!observer.staticMethod()) {
                om.visitVarInsn(Opcodes.ALOAD, 0);
            }
            om.visitVarInsn(Opcodes.ALOAD, eventSlot);
            om.visitMethodInsn(observer.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                    ownerInternal, observer.method().name(), methodDesc, false);
        } else {
            Label skip = new Label();
            om.visitVarInsn(Opcodes.ALOAD, eventSlot);
            om.visitTypeInsn(Opcodes.INSTANCEOF, eventInternal);
            om.visitJumpInsn(Opcodes.IFEQ, skip);
            if (!observer.staticMethod()) {
                om.visitVarInsn(Opcodes.ALOAD, 0);
            }
            om.visitVarInsn(Opcodes.ALOAD, eventSlot);
            om.visitTypeInsn(Opcodes.CHECKCAST, eventInternal);
            om.visitMethodInsn(observer.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                    ownerInternal, observer.method().name(), methodDesc, false);
            om.visitLabel(skip);
        }
        om.visitLabel(tryEnd);
        om.visitJumpInsn(Opcodes.GOTO, done);

        om.visitLabel(rethrow);
        om.visitInsn(Opcodes.ATHROW);

        om.visitLabel(wrap);
        om.visitVarInsn(Opcodes.ASTORE, eventSlot + 1);
        om.visitTypeInsn(Opcodes.NEW, "java/lang/reflect/UndeclaredThrowableException");
        om.visitInsn(Opcodes.DUP);
        om.visitVarInsn(Opcodes.ALOAD, eventSlot + 1);
        om.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/reflect/UndeclaredThrowableException", "<init>",
                "(Ljava/lang/Throwable;)V", false);
        om.visitInsn(Opcodes.ATHROW);

        om.visitLabel(done);
        om.visitInsn(Opcodes.RETURN);
        om.visitMaxs(0, 0);
        om.visitEnd();
    }

    private static void emitConverter(ClassWriter cw, String bridgeInternal, String ownerInternal,
                                      Converter<ClassInfo, MethodInfo> converter,
                                      JandexAnnotationModel.ClassBytesLookup lookup) {
        Type retType = JandexTypes.jandex(converter.type());
        String retDesc = AsmTypes.descriptor(retType);
        MethodInfo method = converter.method();
        String methodDesc = methodDescriptor(method);
        String bridgeDesc = switch (converter.kind()) {
            case PARAMETER_TYPE, DOC_STRING_TYPE -> "(" + LIFETIME_DESC + STRING_DESC + ")" + retDesc;
            case DATA_TABLE_TYPE -> "(" + LIFETIME_DESC + DATA_TABLE_DESC + ")" + retDesc;
            case DEFAULT -> "(" + LIFETIME_DESC + OBJECT_DESC + TYPE_DESC + ")" + retDesc;
        };
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, converter.bridgeMethod(),
                bridgeDesc, null, new String[]{"java/lang/Throwable"});
        mv.visitCode();
        if (converter.kind() == ConverterKind.DATA_TABLE_TYPE) {
            emitDataTableConverter(mv, ownerInternal, converter, method, methodDesc);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            return;
        }
        if (converter.kind() == ConverterKind.DEFAULT && converter.defaultAdapter() != null) {
            TypeAdapter adapter = converter.defaultAdapter();
            String adapterInternal = AsmTypes.internalName(adapter.adapterClass());
            DefaultAdapterSig sig = resolveDefaultAdapter(adapter, lookup);
            String samInternal = sig.samInternal();
            String samMethodDesc = sig.samMethodDesc();
            if (converter.staticMethod()) {
                mv.visitInvokeDynamicInsn(sig.samMethodName(), "()L" + samInternal + ";", AsmTypes.LAMBDA_METAFACTORY,
                        org.objectweb.asm.Type.getType(samMethodDesc),
                        new Handle(Opcodes.H_INVOKESTATIC, ownerInternal, method.name(), methodDesc, false),
                        org.objectweb.asm.Type.getType(samMethodDesc));
            } else {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                        "(Ljava/lang/Class;)Ljava/lang/Object;", true);
                mv.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
                mv.visitInvokeDynamicInsn(sig.samMethodName(),
                        "(L" + ownerInternal + ";)L" + samInternal + ";",
                        AsmTypes.LAMBDA_METAFACTORY,
                        org.objectweb.asm.Type.getType(samMethodDesc),
                        new Handle(Opcodes.H_INVOKEVIRTUAL, ownerInternal, method.name(), methodDesc, false),
                        org.objectweb.asm.Type.getType(samMethodDesc));
            }
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, adapterInternal, adapter.adapterMethod(),
                    sig.adapterMethodDesc(), false);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            return;
        }
        if (!converter.staticMethod()) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                    "(Ljava/lang/Class;)Ljava/lang/Object;", true);
            mv.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
        }
        if (converter.kind() == ConverterKind.PARAMETER_TYPE) {
            if (method.parametersCount() > 1) {
                mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, patternField(converter.bridgeMethod()),
                        "Ljava/util/regex/Pattern;");
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/regex/Pattern", "matcher",
                        "(Ljava/lang/CharSequence;)Ljava/util/regex/Matcher;", false);
                mv.visitVarInsn(Opcodes.ASTORE, 2);
                Label matched = new Label();
                mv.visitVarInsn(Opcodes.ALOAD, 2);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/regex/Matcher", "matches", "()Z", false);
                mv.visitJumpInsn(Opcodes.IFNE, matched);
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalArgumentException");
                mv.visitInsn(Opcodes.DUP);
                String regexp = Objects.requireNonNull(converter.parameterType()).regexps().get(0);
                mv.visitLdcInsn("Parameter value did not match " + regexp);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>",
                        "(Ljava/lang/String;)V", false);
                mv.visitInsn(Opcodes.ATHROW);
                mv.visitLabel(matched);
                List<Integer> outerGroups = outermostCapturingGroups(regexp);
                for (int i = 0; i < method.parametersCount(); i++) {
                    int groupIndex = i < outerGroups.size() ? outerGroups.get(i) : i + 1;
                    mv.visitVarInsn(Opcodes.ALOAD, 2);
                    AsmTypes.emitInt(mv, groupIndex);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/regex/Matcher", "group",
                            "(I)Ljava/lang/String;", false);
                }
            } else {
                mv.visitVarInsn(Opcodes.ALOAD, 1);
            }
        } else if (converter.kind() == ConverterKind.DOC_STRING_TYPE) {
            mv.visitVarInsn(Opcodes.ALOAD, 1);
        } else {
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
        }
        mv.visitMethodInsn(converter.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                ownerInternal, method.name(), methodDesc, false);
        mv.visitInsn(AsmTypes.returnOpcode(retType));
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitDataTableConverter(MethodVisitor mv, String ownerInternal,
                                               Converter<ClassInfo, MethodInfo> converter,
                                               MethodInfo method, String methodDesc) {
        Type retType = JandexTypes.jandex(converter.type());
        switch (converter.dataTableInput()) {
            case DataTableInput.PickleFlowTable ignored -> {
                emitReceiverIfInstance(mv, ownerInternal, converter.staticMethod());
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitMethodInsn(converter.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                        ownerInternal, method.name(), methodDesc, false);
                mv.visitInsn(AsmTypes.returnOpcode(retType));
            }
            case DataTableInput.AdaptedTable adapted -> {
                emitReceiverIfInstance(mv, ownerInternal, converter.staticMethod());
                String adapterInternal = AsmTypes.internalName(adapted.adapter().adapterClass());
                String paramDesc = AsmTypes.descriptor(method.parameterType(0));
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, adapterInternal, adapted.adapter().adapterMethod(),
                        "(" + DATA_TABLE_DESC + ")" + paramDesc, false);
                mv.visitMethodInsn(converter.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                        ownerInternal, method.name(), methodDesc, false);
                mv.visitInsn(AsmTypes.returnOpcode(retType));
            }
            case DataTableInput.EntryMap ignored ->
                    emitMappedTableConverter(mv, ownerInternal, converter, method, methodDesc, "asMaps",
                            "java/util/Map");
            case DataTableInput.RowList ignored ->
                    emitMappedTableConverter(mv, ownerInternal, converter, method, methodDesc, "asLists",
                            "java/util/List");
            case DataTableInput.CellList ignored ->
                    emitCellListConverter(mv, ownerInternal, converter, method, methodDesc);
        }
    }

    private static void emitReceiverIfInstance(MethodVisitor mv, String ownerInternal, boolean isStatic) {
        if (!isStatic) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                    "(Ljava/lang/Class;)Ljava/lang/Object;", true);
            mv.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
        }
    }

    private static void emitMappedTableConverter(MethodVisitor mv, String ownerInternal,
                                                 Converter<ClassInfo, MethodInfo> converter,
                                                 MethodInfo method, String methodDesc, String tableMethod,
                                                 String rowInternal) {
        mv.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ASTORE, 2);
        int iterSlot = 3;
        int instSlot = -1;
        if (!converter.staticMethod()) {
            instSlot = iterSlot++;
            emitReceiverIfInstance(mv, ownerInternal, false);
            mv.visitVarInsn(Opcodes.ASTORE, instSlot);
        }
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DATA_TABLE, tableMethod, "()Ljava/util/List;", false);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "iterator", "()Ljava/util/Iterator;", true);
        mv.visitVarInsn(Opcodes.ASTORE, iterSlot);
        Label loop = new Label();
        Label end = new Label();
        mv.visitLabel(loop);
        mv.visitVarInsn(Opcodes.ALOAD, iterSlot);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true);
        mv.visitJumpInsn(Opcodes.IFEQ, end);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        if (!converter.staticMethod()) {
            mv.visitVarInsn(Opcodes.ALOAD, instSlot);
        }
        mv.visitVarInsn(Opcodes.ALOAD, iterSlot);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;", true);
        mv.visitTypeInsn(Opcodes.CHECKCAST, rowInternal);
        mv.visitMethodInsn(converter.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                ownerInternal, method.name(), methodDesc, false);
        AsmTypes.emitBoxIfPrimitive(mv, method.returnType());
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "add", "(Ljava/lang/Object;)Z", true);
        mv.visitInsn(Opcodes.POP);
        mv.visitJumpInsn(Opcodes.GOTO, loop);
        mv.visitLabel(end);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "unmodifiableList",
                "(Ljava/util/List;)Ljava/util/List;", false);
        mv.visitInsn(Opcodes.ARETURN);
    }

    private static void emitCellListConverter(MethodVisitor mv, String ownerInternal,
                                              Converter<ClassInfo, MethodInfo> converter,
                                              MethodInfo method, String methodDesc) {
        mv.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ASTORE, 2);
        int nextSlot = 3;
        int instSlot = -1;
        if (!converter.staticMethod()) {
            instSlot = nextSlot++;
            emitReceiverIfInstance(mv, ownerInternal, false);
            mv.visitVarInsn(Opcodes.ASTORE, instSlot);
        }
        int rowIter = nextSlot++;
        int cellIter = nextSlot;
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DATA_TABLE, "asLists", "()Ljava/util/List;", false);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "iterator", "()Ljava/util/Iterator;", true);
        mv.visitVarInsn(Opcodes.ASTORE, rowIter);
        Label outer = new Label();
        Label outerEnd = new Label();
        Label inner = new Label();
        Label innerEnd = new Label();
        mv.visitLabel(outer);
        mv.visitVarInsn(Opcodes.ALOAD, rowIter);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true);
        mv.visitJumpInsn(Opcodes.IFEQ, outerEnd);
        mv.visitVarInsn(Opcodes.ALOAD, rowIter);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;", true);
        mv.visitTypeInsn(Opcodes.CHECKCAST, "java/util/List");
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "iterator", "()Ljava/util/Iterator;", true);
        mv.visitVarInsn(Opcodes.ASTORE, cellIter);
        mv.visitLabel(inner);
        mv.visitVarInsn(Opcodes.ALOAD, cellIter);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true);
        mv.visitJumpInsn(Opcodes.IFEQ, innerEnd);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        if (!converter.staticMethod()) {
            mv.visitVarInsn(Opcodes.ALOAD, instSlot);
        }
        mv.visitVarInsn(Opcodes.ALOAD, cellIter);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;", true);
        mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/String");
        mv.visitMethodInsn(converter.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                ownerInternal, method.name(), methodDesc, false);
        AsmTypes.emitBoxIfPrimitive(mv, method.returnType());
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "add", "(Ljava/lang/Object;)Z", true);
        mv.visitInsn(Opcodes.POP);
        mv.visitJumpInsn(Opcodes.GOTO, inner);
        mv.visitLabel(innerEnd);
        mv.visitJumpInsn(Opcodes.GOTO, outer);
        mv.visitLabel(outerEnd);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "unmodifiableList",
                "(Ljava/util/List;)Ljava/util/List;", false);
        mv.visitInsn(Opcodes.ARETURN);
    }

    private record DefaultAdapterSig(String adapterMethodDesc, String samInternal,
                                     String samMethodName, String samMethodDesc) {}

    private static DefaultAdapterSig resolveDefaultAdapter(TypeAdapter adapter,
                                                           JandexAnnotationModel.ClassBytesLookup lookup) {
        String adapterInternal = AsmTypes.internalName(adapter.adapterClass());
        String adapterDesc = findMethodDesc(adapterInternal, adapter.adapterMethod(), 3, lookup);
        if (adapterDesc == null) {
            throw new IllegalStateException("Default adapter method not found: "
                    + adapter.adapterClass() + "." + adapter.adapterMethod());
        }
        org.objectweb.asm.Type[] args = org.objectweb.asm.Type.getArgumentTypes(adapterDesc);
        String samInternal = args[0].getInternalName();
        String[] sam = findSingleAbstractMethod(samInternal, lookup);
        if (sam == null) {
            throw new IllegalStateException("Default adapter functional interface not found: " + samInternal);
        }
        return new DefaultAdapterSig(adapterDesc, samInternal, sam[0], sam[1]);
    }

    private static @Nullable String findMethodDesc(String ownerInternal, String methodName, int arity,
                                                     JandexAnnotationModel.ClassBytesLookup lookup) {
        byte[] bytes = readClassBytes(ownerInternal, lookup);
        if (bytes == null) {
            return null;
        }
        @Nullable String[] found = new @Nullable String[1];
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public @Nullable MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       @Nullable String signature, String @Nullable [] exceptions) {
                if (found[0] == null && name.equals(methodName)
                        && (access & Opcodes.ACC_STATIC) != 0
                        && org.objectweb.asm.Type.getArgumentTypes(descriptor).length == arity) {
                    found[0] = descriptor;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }

    private static String @Nullable [] findSingleAbstractMethod(String ownerInternal,
                                                                JandexAnnotationModel.ClassBytesLookup lookup) {
        byte[] bytes = readClassBytes(ownerInternal, lookup);
        if (bytes == null) {
            return null;
        }
        String[][] found = new String[1][];
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public @Nullable MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       @Nullable String signature, String @Nullable [] exceptions) {
                if (found[0] == null && (access & Opcodes.ACC_ABSTRACT) != 0
                        && (access & Opcodes.ACC_SYNTHETIC) == 0) {
                    found[0] = new String[]{name, descriptor};
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }

    private static byte @Nullable [] readClassBytes(String ownerInternal,
                                                    JandexAnnotationModel.ClassBytesLookup lookup) {
        try (InputStream in = lookup.open(ownerInternal + ".class")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ignored) {
            return null;
        }
    }

    private static List<Integer> outermostCapturingGroups(String regexp) {
        List<Integer> groups = new ArrayList<>();
        int depth = 0;
        int groupNumber = 0;
        boolean inCharClass = false;
        for (int i = 0; i < regexp.length(); i++) {
            char ch = regexp.charAt(i);
            if (ch == '\\') {
                i++;
                continue;
            }
            if (ch == '[') {
                inCharClass = true;
            } else if (ch == ']') {
                inCharClass = false;
            } else if (!inCharClass) {
                if (ch == '(') {
                    boolean nonCapturing = i + 1 < regexp.length() && regexp.charAt(i + 1) == '?'
                            && !(i + 2 < regexp.length() && regexp.charAt(i + 2) == '<'
                                    && i + 3 < regexp.length() && regexp.charAt(i + 3) != '='
                                    && regexp.charAt(i + 3) != '!');
                    if (!nonCapturing) {
                        groupNumber++;
                        if (depth == 0) {
                            groups.add(groupNumber);
                        }
                    }
                    depth++;
                } else if (ch == ')' && depth > 0) {
                    depth--;
                }
            }
        }
        return groups;
    }

    private static void emitStep(ClassWriter cw, String bridgeInternal, String ownerInternal,
                                 GlueStep<ClassInfo, MethodInfo> step,
                                 @Nullable String blockInternal) {
        int captureCount = step.conversions().size();
        StringBuilder desc = new StringBuilder("(").append(LIFETIME_DESC);
        for (int i = 0; i < captureCount; i++) {
            desc.append(STRING_DESC);
        }
        if (blockInternal != null) {
            desc.append('L').append(blockInternal).append(';');
        }
        desc.append(")V");

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, step.bridgeMethod(),
                desc.toString(), null, new String[]{"java/lang/Throwable"});
        mv.visitCode();

        int blockSlot = 1 + captureCount;
        int nextTemp = blockSlot + (blockInternal != null ? 1 : 0);

        // Precompute DocString converted argument if needed
        int docConvertedSlot = -1;
        if (DOC_STRING.equals(blockInternal)) {
            DocConversion<ClassInfo, MethodInfo> doc = step.docString();
            if (doc != null && !doc.asIs() && doc.adapter() == null) {
                Type targetType = step.method().parameterType(captureCount);
                docConvertedSlot = nextTemp;
                nextTemp += AsmTypes.size(targetType);
                int ctSlot = nextTemp++;
                emitDocStringConversion(mv, bridgeInternal, step, doc, targetType, blockSlot, ctSlot,
                        docConvertedSlot);
            }
        }

        if (!step.staticMethod()) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ownerInternal));
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, LIFETIME, "getInstance",
                    "(Ljava/lang/Class;)Ljava/lang/Object;", true);
            mv.visitTypeInsn(Opcodes.CHECKCAST, ownerInternal);
        }

        List<Type> params = step.method().parameterTypes();
        for (int i = 0; i < captureCount; i++) {
            Conversion<ClassInfo, MethodInfo> conversion = step.conversions().get(i);
            Type target = params.get(i);
            int slot = 1 + i;
            switch (conversion) {
                case Conversion.Raw<ClassInfo, MethodInfo> ignored -> mv.visitVarInsn(Opcodes.ALOAD, slot);
                case Conversion.Parsed<ClassInfo, MethodInfo> parsed -> emitParsed(mv, parsed.call(), target, slot);
                case Conversion.Converted<ClassInfo, MethodInfo> converted -> {
                    Converter<ClassInfo, MethodInfo> conv = converted.converter();
                    String convBridge = AsmTypes.internalName(AsmTypes.bridgeBinaryName(conv.owner().name().toString()));
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitVarInsn(Opcodes.ALOAD, slot);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, convBridge, conv.bridgeMethod(),
                            "(" + LIFETIME_DESC + STRING_DESC + ")"
                                    + AsmTypes.descriptor(JandexTypes.jandex(conv.type())), false);
                    emitAdaptReturn(mv, JandexTypes.jandex(conv.type()), target);
                }
                case Conversion.Defaulted<ClassInfo, MethodInfo> defaulted -> {
                    mv.visitVarInsn(Opcodes.ALOAD, slot);
                    emitDefaultCall(mv, bridgeInternal, step, defaulted.converter(), defaulted.parameter(), target);
                }
            }
        }

        if (blockInternal != null) {
            Type target = params.get(captureCount);
            if (DATA_TABLE.equals(blockInternal)) {
                TableConversion<ClassInfo, MethodInfo> table = step.table();
                mv.visitVarInsn(Opcodes.ALOAD, blockSlot);
                if (table != null && table.transpose()) {
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DATA_TABLE, "transpose",
                            "()" + DATA_TABLE_DESC, false);
                }
                Converter<ClassInfo, MethodInfo> conv = table != null ? table.converter() : null;
                Converter<ClassInfo, MethodInfo> def = table != null ? table.defaultConverter() : null;
                if (conv != null) {
                    mv.visitVarInsn(Opcodes.ASTORE, nextTemp);
                    String convBridge = AsmTypes.internalName(AsmTypes.bridgeBinaryName(conv.owner().name().toString()));
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitVarInsn(Opcodes.ALOAD, nextTemp);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, convBridge, conv.bridgeMethod(),
                            "(" + LIFETIME_DESC + DATA_TABLE_DESC + ")"
                                    + AsmTypes.descriptor(JandexTypes.jandex(conv.type())), false);
                    emitAdaptReturn(mv, JandexTypes.jandex(conv.type()), target);
                } else if (def != null) {
                    emitDefaultCall(mv, bridgeInternal, step, def, captureCount, target);
                } else if (table != null && table.adapter() != null) {
                    TypeAdapter adapter = table.adapter();
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, AsmTypes.internalName(adapter.adapterClass()),
                            adapter.adapterMethod(), "(" + DATA_TABLE_DESC + ")" + AsmTypes.descriptor(target), false);
                }
            } else {
                DocConversion<ClassInfo, MethodInfo> doc = step.docString();
                if (doc != null && doc.adapter() != null) {
                    TypeAdapter adapter = doc.adapter();
                    mv.visitVarInsn(Opcodes.ALOAD, blockSlot);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, AsmTypes.internalName(adapter.adapterClass()),
                            adapter.adapterMethod(), "(L" + DOC_STRING + ";)" + AsmTypes.descriptor(target), false);
                } else if (docConvertedSlot >= 0) {
                    mv.visitVarInsn(AsmTypes.loadOpcode(target), docConvertedSlot);
                } else {
                    mv.visitVarInsn(Opcodes.ALOAD, blockSlot);
                }
            }
        }

        mv.visitMethodInsn(step.staticMethod() ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                ownerInternal, step.method().name(), methodDescriptor(step.method()), false);
        // Handle non-void step return values cleanly (discard)
        Type returnType = step.method().returnType();
        if (returnType.kind() != Type.Kind.VOID) {
            mv.visitInsn(AsmTypes.size(returnType) == 2 ? Opcodes.POP2 : Opcodes.POP);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitDocStringConversion(MethodVisitor mv, String bridgeInternal,
                                                GlueStep<ClassInfo, MethodInfo> step,
                                                DocConversion<ClassInfo, MethodInfo> doc, Type target, int docSlot,
                                                int ctSlot, int outSlot) {
        int lastIndex = step.conversions().size();
        if (doc.converters().isEmpty()) {
            mv.visitVarInsn(Opcodes.ALOAD, docSlot);
            emitDefaultCall(mv, bridgeInternal, step, Objects.requireNonNull(doc.defaultConverter()),
                    lastIndex, target);
            mv.visitVarInsn(storeOpcode(target), outSlot);
            return;
        }
        Label nonNull = new Label();
        Label haveCt = new Label();
        mv.visitVarInsn(Opcodes.ALOAD, docSlot);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DOC_STRING, "contentType", "()Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.DUP);
        mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull);
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn("");
        mv.visitJumpInsn(Opcodes.GOTO, haveCt);
        mv.visitLabel(nonNull);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "strip", "()Ljava/lang/String;", false);
        mv.visitLabel(haveCt);
        mv.visitVarInsn(Opcodes.ASTORE, ctSlot);

        Label end = new Label();
        for (Converter<ClassInfo, MethodInfo> converter : doc.converters()) {
            Label match = new Label();
            Label next = new Label();
            if (converter.contentTypes().isEmpty()) {
                mv.visitVarInsn(Opcodes.ALOAD, ctSlot);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "isEmpty", "()Z", false);
                mv.visitJumpInsn(Opcodes.IFEQ, next);
            } else {
                for (String contentType : converter.contentTypes()) {
                    mv.visitVarInsn(Opcodes.ALOAD, ctSlot);
                    mv.visitLdcInsn(contentType);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equalsIgnoreCase",
                            "(Ljava/lang/String;)Z", false);
                    mv.visitJumpInsn(Opcodes.IFNE, match);
                }
                mv.visitJumpInsn(Opcodes.GOTO, next);
            }
            mv.visitLabel(match);
            String convBridge = AsmTypes.internalName(AsmTypes.bridgeBinaryName(converter.owner().name().toString()));
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, docSlot);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, DOC_STRING, "content", "()Ljava/lang/String;", false);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, convBridge, converter.bridgeMethod(),
                    "(" + LIFETIME_DESC + STRING_DESC + ")"
                            + AsmTypes.descriptor(JandexTypes.jandex(converter.type())), false);
            emitAdaptReturn(mv, JandexTypes.jandex(converter.type()), target);
            mv.visitVarInsn(storeOpcode(target), outSlot);
            mv.visitJumpInsn(Opcodes.GOTO, end);
            mv.visitLabel(next);
        }
        if (doc.defaultConverter() != null) {
            mv.visitVarInsn(Opcodes.ALOAD, docSlot);
            emitDefaultCall(mv, bridgeInternal, step, doc.defaultConverter(), lastIndex, target);
            mv.visitVarInsn(storeOpcode(target), outSlot);
        } else {
            mv.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalArgumentException");
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn("no @DocStringType converts DocString into " + target);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>",
                    "(Ljava/lang/String;)V", false);
            mv.visitInsn(Opcodes.ATHROW);
        }
        mv.visitLabel(end);
    }

    private static void emitDefaultCall(MethodVisitor mv, String bridgeInternal, GlueStep<ClassInfo, MethodInfo> step,
                                        Converter<ClassInfo, MethodInfo> converter, int paramIndex, Type target) {
        // Stack currently has: from
        String convBridge = AsmTypes.internalName(AsmTypes.bridgeBinaryName(converter.owner().name().toString()));
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitInsn(Opcodes.SWAP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, bridgeInternal, typesField(step), "[Ljava/lang/reflect/Type;");
        AsmTypes.emitInt(mv, paramIndex);
        mv.visitInsn(Opcodes.AALOAD);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, convBridge, converter.bridgeMethod(),
                "(" + LIFETIME_DESC + OBJECT_DESC + TYPE_DESC + ")"
                        + AsmTypes.descriptor(JandexTypes.jandex(converter.type())), false);
        emitBoxAndCast(mv, JandexTypes.jandex(converter.type()), target);
    }

    private static void emitParsed(MethodVisitor mv, String call, Type target, int slot) {
        boolean primitive = target.kind() == Type.Kind.PRIMITIVE;
        if (primitive) {
            mv.visitVarInsn(Opcodes.ALOAD, slot);
            emitParserCall(mv, call);
            return;
        }
        Label isNull = new Label();
        Label done = new Label();
        mv.visitVarInsn(Opcodes.ALOAD, slot);
        mv.visitJumpInsn(Opcodes.IFNULL, isNull);
        mv.visitVarInsn(Opcodes.ALOAD, slot);
        emitParserCall(mv, call);
        mv.visitJumpInsn(Opcodes.GOTO, done);
        mv.visitLabel(isNull);
        mv.visitInsn(Opcodes.ACONST_NULL);
        mv.visitLabel(done);
    }

    private static void emitParserCall(MethodVisitor mv, String call) {
        switch (call) {
            case "Boolean.parseBoolean" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean",
                    "parseBoolean", "(Ljava/lang/String;)Z", false);
            case "Boolean.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Boolean;", false);
            case "Byte.parseByte" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Byte",
                    "parseByte", "(Ljava/lang/String;)B", false);
            case "Byte.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Byte",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Byte;", false);
            case "Short.parseShort" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Short",
                    "parseShort", "(Ljava/lang/String;)S", false);
            case "Short.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Short",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Short;", false);
            case "Integer.parseInt" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer",
                    "parseInt", "(Ljava/lang/String;)I", false);
            case "Integer.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Integer;", false);
            case "Long.parseLong" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long",
                    "parseLong", "(Ljava/lang/String;)J", false);
            case "Long.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Long;", false);
            case "Float.parseFloat" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float",
                    "parseFloat", "(Ljava/lang/String;)F", false);
            case "Float.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Float;", false);
            case "Double.parseDouble" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double",
                    "parseDouble", "(Ljava/lang/String;)D", false);
            case "Double.valueOf" -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double",
                    "valueOf", "(Ljava/lang/String;)Ljava/lang/Double;", false);
            case "new java.math.BigInteger" -> {
                mv.visitTypeInsn(Opcodes.NEW, "java/math/BigInteger");
                mv.visitInsn(Opcodes.DUP_X1);
                mv.visitInsn(Opcodes.SWAP);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/math/BigInteger", "<init>",
                        "(Ljava/lang/String;)V", false);
            }
            case "new java.math.BigDecimal" -> {
                mv.visitTypeInsn(Opcodes.NEW, "java/math/BigDecimal");
                mv.visitInsn(Opcodes.DUP_X1);
                mv.visitInsn(Opcodes.SWAP);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/math/BigDecimal", "<init>",
                        "(Ljava/lang/String;)V", false);
            }
            default -> throw new IllegalArgumentException("unsupported parser call: " + call);
        }
    }

    private static void emitAdaptReturn(MethodVisitor mv, Type returned, Type target) {
        if (returned.kind() == Type.Kind.PRIMITIVE && target.kind() != Type.Kind.PRIMITIVE) {
            AsmTypes.emitBoxIfPrimitive(mv, returned);
        } else if (returned.kind() != Type.Kind.PRIMITIVE && target.kind() == Type.Kind.PRIMITIVE) {
            AsmTypes.emitUnboxIfPrimitive(mv, target);
        } else if (returned.kind() != Type.Kind.PRIMITIVE && !returned.name().equals(target.name())) {
            mv.visitTypeInsn(Opcodes.CHECKCAST, AsmTypes.erasedInternal(target));
        }
    }

    private static void emitBoxAndCast(MethodVisitor mv, Type returned, Type target) {
        if (returned.kind() == Type.Kind.PRIMITIVE) {
            if (target.kind() == Type.Kind.PRIMITIVE) {
                return;
            }
            AsmTypes.emitBoxIfPrimitive(mv, returned);
            mv.visitTypeInsn(Opcodes.CHECKCAST, AsmTypes.erasedInternal(target));
        } else {
            AsmTypes.emitUnboxIfPrimitive(mv, target);
        }
    }

    private static int storeOpcode(Type type) {
        if (type.kind() != Type.Kind.PRIMITIVE) {
            return Opcodes.ASTORE;
        }
        return switch (type.asPrimitiveType().primitive()) {
            case LONG -> Opcodes.LSTORE;
            case FLOAT -> Opcodes.FSTORE;
            case DOUBLE -> Opcodes.DSTORE;
            default -> Opcodes.ISTORE;
        };
    }

    static String methodDescriptor(MethodInfo method) {
        StringBuilder desc = new StringBuilder("(");
        for (Type param : method.parameterTypes()) {
            desc.append(AsmTypes.descriptor(param));
        }
        return desc.append(')').append(AsmTypes.descriptor(method.returnType())).toString();
    }
}
