package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DataTableInput;
import io.github.pickleflow.glue.model.api.TypeAdapter;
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
import java.util.Objects;

import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.DATA_TABLE;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.DATA_TABLE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.LIFETIME_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.OBJECT_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.STRING_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.TYPE_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.methodDescriptor;
import static io.github.pickleflow.indexer.internal.BytecodeBridgeWriter.patternField;

/**
 * Emits the bridge methods of converters: parameter types, table and DocString types and default converters, each
 * calling its glue method.
 */
final class ConverterBridges {

    private ConverterBridges() {}

    static void emitConverter(ClassWriter cw, String bridgeInternal, String ownerInternal,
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
}
