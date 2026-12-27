package io.github.pickleflow.indexer;

import org.jboss.jandex.DotName;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.Locale;

/**
 * Shared ASM helpers for internal names, descriptors, constant loads, primitive boxing, and safe frame computation.
 */
final class AsmTypes {

    static final Handle LAMBDA_METAFACTORY = new Handle(
            Opcodes.H_INVOKESTATIC,
            "java/lang/invoke/LambdaMetafactory",
            "metafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                    + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                    + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
            false);

    private AsmTypes() {}

    /** A {@link ClassWriter} computing stack-map frames without classloading user bytecode. */
    static ClassWriter frameWriter() {
        return new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                if (type1.equals(type2)) {
                    return type1;
                }
                if (type1.equals("java/lang/Throwable") || type2.equals("java/lang/Throwable")) {
                    return "java/lang/Throwable";
                }
                if (isCoreThrowable(type1) && isCoreThrowable(type2)) {
                    return "java/lang/Throwable";
                }
                return "java/lang/Object";
            }

            private static boolean isCoreThrowable(String type) {
                return type.equals("java/lang/Error")
                        || type.equals("java/lang/Exception")
                        || type.equals("java/lang/RuntimeException");
            }
        };
    }

    static String internalName(String binaryName) {
        return binaryName.replace('.', '/');
    }

    static String internalName(DotName name) {
        return name.toString().replace('.', '/');
    }

    static String descriptor(Type type) {
        return switch (type.kind()) {
            case VOID -> "V";
            case PRIMITIVE -> switch (type.asPrimitiveType().primitive()) {
                case BOOLEAN -> "Z";
                case BYTE -> "B";
                case SHORT -> "S";
                case CHAR -> "C";
                case INT -> "I";
                case LONG -> "J";
                case FLOAT -> "F";
                case DOUBLE -> "D";
            };
            case ARRAY -> "[".repeat(type.asArrayType().dimensions()) + descriptor(type.asArrayType().constituent());
            case CLASS, PARAMETERIZED_TYPE -> "L" + internalName(type.name()) + ";";
            case TYPE_VARIABLE -> type.asTypeVariable().bounds().isEmpty()
                    ? "Ljava/lang/Object;" : descriptor(type.asTypeVariable().bounds().get(0));
            case WILDCARD_TYPE -> type.asWildcardType().extendsBound() != null
                    ? descriptor(type.asWildcardType().extendsBound()) : "Ljava/lang/Object;";
            default -> "Ljava/lang/Object;";
        };
    }

    /**
     * {@code type} named as {@link java.lang.reflect.Type#getTypeName()} names it, keeping generic type arguments
     * (such as {@code java.util.List<com.acme.CartSteps$Entry>}), matching Cucumber's {@code MethodFormat.FULL}.
     */
    static String typeName(Type type) {
        return switch (type.kind()) {
            case VOID -> "void";
            case PRIMITIVE -> type.asPrimitiveType().primitive().name().toLowerCase(Locale.ROOT);
            case ARRAY -> typeName(type.asArrayType().constituent()) + "[]".repeat(type.asArrayType().dimensions());
            case CLASS -> type.name().toString();
            case PARAMETERIZED_TYPE -> {
                var parameterized = type.asParameterizedType();
                StringBuilder out = new StringBuilder(parameterized.name().toString());
                if (!parameterized.arguments().isEmpty()) {
                    out.append('<');
                    for (int i = 0; i < parameterized.arguments().size(); i++) {
                        if (i > 0) {
                            out.append(", ");
                        }
                        out.append(typeName(parameterized.arguments().get(i)));
                    }
                    out.append('>');
                }
                yield out.toString();
            }
            case TYPE_VARIABLE -> type.asTypeVariable().identifier();
            case WILDCARD_TYPE -> {
                var wildcard = type.asWildcardType();
                if (wildcard.superBound() != null) {
                    yield "? super " + typeName(wildcard.superBound());
                }
                Type upper = wildcard.extendsBound();
                if (upper != null && !"java.lang.Object".equals(upper.name().toString())) {
                    yield "? extends " + typeName(upper);
                }
                yield "?";
            }
            default -> "java.lang.Object";
        };
    }

    /**
     * {@code method} as Cucumber's {@code match.location} names it: its class, its name and its generic parameter
     * types (as {@link java.lang.reflect.Type#getTypeName()} formats them), separated by commas with no spaces, such
     * as {@code com.acme.CartSteps.add(int,java.util.List<java.lang.String>)}.
     */
    static String methodName(MethodInfo method) {
        StringBuilder name = new StringBuilder(method.declaringClass().name().toString()).append('.')
                .append(method.name()).append('(');
        for (int i = 0; i < method.parametersCount(); i++) {
            name.append(i > 0 ? "," : "").append(typeName(method.parameterType(i)));
        }
        return name.append(')').toString();
    }

    static String erasedInternal(Type type) {
        return switch (type.kind()) {
            case CLASS, PARAMETERIZED_TYPE -> internalName(type.name());
            case ARRAY -> descriptor(type);
            case TYPE_VARIABLE -> type.asTypeVariable().bounds().isEmpty()
                    ? "java/lang/Object" : erasedInternal(type.asTypeVariable().bounds().get(0));
            default -> "java/lang/Object";
        };
    }

    static int loadOpcode(Type type) {
        if (type.kind() != Type.Kind.PRIMITIVE) {
            return Opcodes.ALOAD;
        }
        return switch (type.asPrimitiveType().primitive()) {
            case LONG -> Opcodes.LLOAD;
            case FLOAT -> Opcodes.FLOAD;
            case DOUBLE -> Opcodes.DLOAD;
            default -> Opcodes.ILOAD;
        };
    }

    static int returnOpcode(Type type) {
        return switch (type.kind()) {
            case VOID -> Opcodes.RETURN;
            case PRIMITIVE -> switch (type.asPrimitiveType().primitive()) {
                case LONG -> Opcodes.LRETURN;
                case FLOAT -> Opcodes.FRETURN;
                case DOUBLE -> Opcodes.DRETURN;
                default -> Opcodes.IRETURN;
            };
            default -> Opcodes.ARETURN;
        };
    }

    static int size(Type type) {
        if (type.kind() == Type.Kind.PRIMITIVE) {
            return switch (type.asPrimitiveType().primitive()) {
                case LONG, DOUBLE -> 2;
                default -> 1;
            };
        }
        return 1;
    }

    static String boxedInternal(Type type) {
        if (type.kind() != Type.Kind.PRIMITIVE) {
            return erasedInternal(type);
        }
        return switch (type.asPrimitiveType().primitive()) {
            case BOOLEAN -> "java/lang/Boolean";
            case BYTE -> "java/lang/Byte";
            case SHORT -> "java/lang/Short";
            case CHAR -> "java/lang/Character";
            case INT -> "java/lang/Integer";
            case LONG -> "java/lang/Long";
            case FLOAT -> "java/lang/Float";
            case DOUBLE -> "java/lang/Double";
        };
    }

    static void emitBoxIfPrimitive(MethodVisitor mv, Type type) {
        if (type.kind() != Type.Kind.PRIMITIVE) {
            return;
        }
        String boxed = boxedInternal(type);
        String prim = descriptor(type);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, boxed, "valueOf", "(" + prim + ")L" + boxed + ";", false);
    }

    static void emitUnboxIfPrimitive(MethodVisitor mv, Type type) {
        if (type.kind() != Type.Kind.PRIMITIVE) {
            mv.visitTypeInsn(Opcodes.CHECKCAST, erasedInternal(type));
            return;
        }
        String boxed = boxedInternal(type);
        mv.visitTypeInsn(Opcodes.CHECKCAST, boxed);
        String prim = descriptor(type);
        String method = switch (type.asPrimitiveType().primitive()) {
            case BOOLEAN -> "booleanValue";
            case BYTE -> "byteValue";
            case SHORT -> "shortValue";
            case CHAR -> "charValue";
            case INT -> "intValue";
            case LONG -> "longValue";
            case FLOAT -> "floatValue";
            case DOUBLE -> "doubleValue";
        };
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, boxed, method, "()" + prim, false);
    }

    static void emitInt(MethodVisitor mv, int value) {
        if (value >= -1 && value <= 5) {
            mv.visitInsn(Opcodes.ICONST_0 + value);
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            mv.visitIntInsn(Opcodes.BIPUSH, value);
        } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            mv.visitIntInsn(Opcodes.SIPUSH, value);
        } else {
            mv.visitLdcInsn(value);
        }
    }

    static void emitClassLiteral(MethodVisitor mv, Type type) {
        if (type.kind() == Type.Kind.PRIMITIVE) {
            mv.visitFieldInsn(Opcodes.GETSTATIC, boxedInternal(type), "TYPE", "Ljava/lang/Class;");
        } else {
            mv.visitLdcInsn(org.objectweb.asm.Type.getType(descriptor(type)));
        }
    }

    static void emitDefaultReturn(MethodVisitor mv, Type type) {
        if (type.kind() == Type.Kind.PRIMITIVE) {
            switch (type.asPrimitiveType().primitive()) {
                case LONG -> {
                    mv.visitInsn(Opcodes.LCONST_0);
                    mv.visitInsn(Opcodes.LRETURN);
                }
                case FLOAT -> {
                    mv.visitInsn(Opcodes.FCONST_0);
                    mv.visitInsn(Opcodes.FRETURN);
                }
                case DOUBLE -> {
                    mv.visitInsn(Opcodes.DCONST_0);
                    mv.visitInsn(Opcodes.DRETURN);
                }
                default -> {
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                }
            }
        } else if (type.kind() == Type.Kind.VOID) {
            mv.visitInsn(Opcodes.RETURN);
        } else {
            mv.visitInsn(Opcodes.ACONST_NULL);
            mv.visitInsn(Opcodes.ARETURN);
        }
    }

    /** Bridge class binary name, e.g. {@code com.acme.Outer_Inner__PickleFlow}. */
    static String bridgeBinaryName(String ownerBinaryName) {
        int dot = ownerBinaryName.lastIndexOf('.');
        String pkg = dot < 0 ? "" : ownerBinaryName.substring(0, dot);
        String local = (dot < 0 ? ownerBinaryName : ownerBinaryName.substring(dot + 1)).replace('$', '_');
        return (pkg.isEmpty() ? "" : pkg + ".") + local + "__PickleFlow";
    }

    /** Tag implementation binary name, e.g. {@code com.acme.Tags_Retry__Tag}. */
    static String tagImplBinaryName(String annotationBinaryName) {
        int dot = annotationBinaryName.lastIndexOf('.');
        String pkg = dot < 0 ? "" : annotationBinaryName.substring(0, dot);
        String local = (dot < 0 ? annotationBinaryName : annotationBinaryName.substring(dot + 1)).replace('$', '_');
        return (pkg.isEmpty() ? "" : pkg + ".") + local + "__Tag";
    }
}
