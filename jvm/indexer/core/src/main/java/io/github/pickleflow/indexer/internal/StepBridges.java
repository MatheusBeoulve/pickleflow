package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.List;
import java.util.Objects;

import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.DATA_TABLE;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.DATA_TABLE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.DOC_STRING;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.OBJECT_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.STRING_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.TYPE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.methodDescriptor;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.typesField;

/**
 * Emits the bridge methods of steps: each converts the step's captures and block as its definition binds them, and
 * calls its glue method.
 */
final class StepBridges {

    private StepBridges() {}

    static void emitStep(ClassWriter cw, String bridgeInternal, String ownerInternal,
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
}
