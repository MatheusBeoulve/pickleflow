package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.HookParameter;
import io.github.pickleflow.glue.model.api.HookPhase;
import io.github.pickleflow.glue.model.api.Observer;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.EVENT;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.EVENT_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.EVENT_LISTENER_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.EXECUTION;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.EXECUTION_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.methodDescriptor;

/** Emits the bridge methods of arounds and observers: each calls its glue method as the run wraps or tells it. */
final class HookBridges {

    private HookBridges() {}

    static void emitAround(ClassWriter cw, String ownerInternal, Hook<ClassInfo, MethodInfo> around) {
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

    static void emitObserver(ClassWriter cw, String bridgeInternal, String ownerInternal,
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
}
