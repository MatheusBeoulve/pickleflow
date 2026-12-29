package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Generates {@code <Annotation>__Tag.class} annotation implementations directly as JVM bytecode via ASM, eliminating
 * reflection and {@code javac} compilation of generated tag classes.
 */
public final class BytecodeTagWriter {

    private final IndexView index;
    private final Function<DotName, @Nullable TagType> tagTypes;
    private final Set<DotName> needed = new LinkedHashSet<>();

    public BytecodeTagWriter(IndexView index, Function<DotName, @Nullable TagType> tagTypes) {
        this.index = index;
        this.tagTypes = tagTypes;
    }

    public Set<DotName> needed() {
        return needed;
    }

    public void need(DotName annotation) {
        if (!needed.add(annotation)) {
            return;
        }
        ClassInfo info = index.getClassByName(annotation);
        if (info == null) {
            return;
        }
        for (MethodInfo member : members(info)) {
            Type type = member.returnType();
            Type component = type.kind() == Type.Kind.ARRAY ? type.asArrayType().constituent() : type;
            if (component.kind() == Type.Kind.CLASS) {
                ClassInfo nested = index.getClassByName(component.name());
                if (nested != null && nested.isAnnotation()) {
                    need(nested.name());
                }
            }
        }
    }

    public byte[] write(ClassInfo annotation) {
        String implBinary = AsmTypes.tagImplBinaryName(annotation.name().toString());
        String implInternal = AsmTypes.internalName(implBinary);
        String annInternal = AsmTypes.internalName(annotation.name());
        List<MethodInfo> members = members(annotation);
        TagType tagType = tagTypes.apply(annotation.name());
        boolean namesClasses = false;
        for (MethodInfo member : members) {
            Type component = member.returnType().kind() == Type.Kind.ARRAY
                    ? member.returnType().asArrayType().constituent() : member.returnType();
            if (component.name().toString().equals("java.lang.Class")) {
                namesClasses = true;
            }
        }

        ClassWriter cw = AsmTypes.frameWriter();
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                implInternal, null, "java/lang/Object", new String[]{annInternal});

        for (MethodInfo member : members) {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, member.name(),
                    AsmTypes.descriptor(member.returnType()), null, null).visitEnd();
        }

        emitConstructor(cw, implInternal, members);
        emitGetters(cw, implInternal, members);
        emitAnnotationType(cw, annInternal);
        emitEquals(cw, implInternal, annInternal, members);
        emitHashCode(cw, implInternal, members);
        emitToString(cw, implInternal, annotation.name().toString(), members);
        emitFactoryOf(cw, implInternal, annInternal, annotation.simpleName(), members, tagType);
        if (namesClasses) {
            emitTypeMethod(cw, implInternal);
            emitNamedMethod(cw, implInternal);
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static List<MethodInfo> members(ClassInfo annotation) {
        List<MethodInfo> members = new ArrayList<>();
        for (MethodInfo method : annotation.methods()) {
            if (!Modifier.isStatic(method.flags()) && method.parametersCount() == 0
                    && !method.name().startsWith("<")) {
                members.add(method);
            }
        }
        members.sort(Comparator.comparing(MethodInfo::name));
        return members;
    }

    private static void emitConstructor(ClassWriter cw, String implInternal, List<MethodInfo> members) {
        StringBuilder desc = new StringBuilder("(");
        for (MethodInfo member : members) {
            desc.append(AsmTypes.descriptor(member.returnType()));
        }
        desc.append(")V");
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", desc.toString(), null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        int slot = 1;
        for (MethodInfo member : members) {
            Type type = member.returnType();
            String fieldDesc = AsmTypes.descriptor(type);
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(AsmTypes.loadOpcode(type), slot);
            if (type.kind() == Type.Kind.ARRAY) {
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, fieldDesc, "clone", "()Ljava/lang/Object;", false);
                mv.visitTypeInsn(Opcodes.CHECKCAST, fieldDesc);
            } else if (type.kind() != Type.Kind.PRIMITIVE) {
                mv.visitLdcInsn(member.name());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Objects", "requireNonNull",
                        "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;", false);
                mv.visitTypeInsn(Opcodes.CHECKCAST, AsmTypes.erasedInternal(type));
            }
            mv.visitFieldInsn(Opcodes.PUTFIELD, implInternal, member.name(), fieldDesc);
            slot += AsmTypes.size(type);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitGetters(ClassWriter cw, String implInternal, List<MethodInfo> members) {
        for (MethodInfo member : members) {
            Type type = member.returnType();
            String fieldDesc = AsmTypes.descriptor(type);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, member.name(), "()" + fieldDesc, null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitFieldInsn(Opcodes.GETFIELD, implInternal, member.name(), fieldDesc);
            if (type.kind() == Type.Kind.ARRAY) {
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, fieldDesc, "clone", "()Ljava/lang/Object;", false);
                mv.visitTypeInsn(Opcodes.CHECKCAST, fieldDesc);
            }
            mv.visitInsn(AsmTypes.returnOpcode(type));
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }
    }

    private static void emitAnnotationType(ClassWriter cw, String annInternal) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "annotationType", "()Ljava/lang/Class;", null, null);
        mv.visitCode();
        mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(annInternal));
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitEquals(ClassWriter cw, String implInternal, String annInternal, List<MethodInfo> members) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "equals", "(Ljava/lang/Object;)Z", null, null);
        mv.visitCode();
        Label fail = new Label();
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitTypeInsn(Opcodes.INSTANCEOF, annInternal);
        mv.visitJumpInsn(Opcodes.IFEQ, fail);
        if (!members.isEmpty()) {
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitTypeInsn(Opcodes.CHECKCAST, annInternal);
            mv.visitVarInsn(Opcodes.ASTORE, 2);
            for (MethodInfo member : members) {
                Type type = member.returnType();
                String fieldDesc = AsmTypes.descriptor(type);
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitFieldInsn(Opcodes.GETFIELD, implInternal, member.name(), fieldDesc);
                mv.visitVarInsn(Opcodes.ALOAD, 2);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, annInternal, member.name(), "()" + fieldDesc, true);
                if (type.kind() == Type.Kind.ARRAY) {
                    String eqDesc = arrayEqualsDesc(type.asArrayType().constituent());
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "equals", eqDesc, false);
                    mv.visitJumpInsn(Opcodes.IFEQ, fail);
                } else if (type.kind() == Type.Kind.PRIMITIVE) {
                    switch (type.asPrimitiveType().primitive()) {
                        case FLOAT -> {
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "compare", "(FF)I", false);
                            mv.visitJumpInsn(Opcodes.IFNE, fail);
                        }
                        case DOUBLE -> {
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "compare", "(DD)I", false);
                            mv.visitJumpInsn(Opcodes.IFNE, fail);
                        }
                        case LONG -> {
                            mv.visitInsn(Opcodes.LCMP);
                            mv.visitJumpInsn(Opcodes.IFNE, fail);
                        }
                        default -> mv.visitJumpInsn(Opcodes.IF_ICMPNE, fail);
                    }
                } else {
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "equals",
                            "(Ljava/lang/Object;)Z", false);
                    mv.visitJumpInsn(Opcodes.IFEQ, fail);
                }
            }
        }
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitLabel(fail);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitHashCode(ClassWriter cw, String implInternal, List<MethodInfo> members) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "hashCode", "()I", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitVarInsn(Opcodes.ISTORE, 1);
        for (MethodInfo member : members) {
            Type type = member.returnType();
            String fieldDesc = AsmTypes.descriptor(type);
            mv.visitVarInsn(Opcodes.ILOAD, 1);
            mv.visitLdcInsn(127 * member.name().hashCode());
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitFieldInsn(Opcodes.GETFIELD, implInternal, member.name(), fieldDesc);
            if (type.kind() == Type.Kind.ARRAY) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "hashCode",
                        arrayHashDesc(type.asArrayType().constituent()), false);
            } else if (type.kind() == Type.Kind.PRIMITIVE) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, AsmTypes.boxedInternal(type), "hashCode",
                        "(" + fieldDesc + ")I", false);
            } else {
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "hashCode", "()I", false);
            }
            mv.visitInsn(Opcodes.IXOR);
            mv.visitInsn(Opcodes.IADD);
            mv.visitVarInsn(Opcodes.ISTORE, 1);
        }
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitToString(ClassWriter cw, String implInternal, String annBinary, List<MethodInfo> members) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "toString", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn("@" + annBinary + "(");
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false);
        for (int i = 0; i < members.size(); i++) {
            MethodInfo member = members.get(i);
            Type type = member.returnType();
            String fieldDesc = AsmTypes.descriptor(type);
            if (i > 0) {
                mv.visitLdcInsn(", ");
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                        "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
            }
            mv.visitLdcInsn(member.name() + "=");
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitFieldInsn(Opcodes.GETFIELD, implInternal, member.name(), fieldDesc);
            if (type.kind() == Type.Kind.ARRAY) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "toString",
                        arrayToStringDesc(type.asArrayType().constituent()), false);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                        "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
            } else {
                String appendDesc;
                if (type.kind() == Type.Kind.PRIMITIVE) {
                    appendDesc = switch (type.asPrimitiveType().primitive()) {
                        case BYTE, SHORT -> "(I)Ljava/lang/StringBuilder;";
                        default -> "(" + fieldDesc + ")Ljava/lang/StringBuilder;";
                    };
                } else {
                    appendDesc = "(Ljava/lang/Object;)Ljava/lang/StringBuilder;";
                }
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", appendDesc, false);
            }
        }
        mv.visitIntInsn(Opcodes.BIPUSH, ')');
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(C)Ljava/lang/StringBuilder;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private void emitFactoryOf(ClassWriter cw, String implInternal, String annInternal, String simpleName,
                               List<MethodInfo> members, @Nullable TagType tagType) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "of",
                "(Ljava/util/Map;)L" + annInternal + ";", null, null);
        mv.visitCode();

        int nextSlot = 1;
        int[] convertedSlots = new int[members.size()];
        for (int i = 0; i < members.size(); i++) {
            MethodInfo member = members.get(i);
            String attr = member.name();
            TagAttribute declared = tagType == null ? null : tagType.attribute(attr).orElse(null);
            Object fallback = declared == null ? null : declared.defaultValue();
            int rawSlot = nextSlot++;
            if (fallback != null) {
                Label absent = new Label();
                Label done = new Label();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitLdcInsn(attr);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "containsKey",
                        "(Ljava/lang/Object;)Z", true);
                mv.visitJumpInsn(Opcodes.IFEQ, absent);
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitLdcInsn(attr);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "get",
                        "(Ljava/lang/Object;)Ljava/lang/Object;", true);
                mv.visitJumpInsn(Opcodes.GOTO, done);
                mv.visitLabel(absent);
                emitLiteralObject(mv, fallback);
                mv.visitLabel(done);
                mv.visitVarInsn(Opcodes.ASTORE, rawSlot);
            } else {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitLdcInsn(attr);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "get",
                        "(Ljava/lang/Object;)Ljava/lang/Object;", true);
                mv.visitLdcInsn("@" + simpleName + " gives no value for '" + attr + "'");
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Objects", "requireNonNull",
                        "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;", false);
                mv.visitVarInsn(Opcodes.ASTORE, rawSlot);
            }

            Type type = member.returnType();
            int targetSlot = nextSlot;
            convertedSlots[i] = targetSlot;
            if (type.kind() == Type.Kind.ARRAY) {
                Type component = type.asArrayType().constituent();
                int listSlot = nextSlot++;
                int arrSlot = nextSlot++;
                int idxSlot = nextSlot++;
                convertedSlots[i] = arrSlot;
                Label notList = new Label();
                Label haveList = new Label();
                mv.visitVarInsn(Opcodes.ALOAD, rawSlot);
                mv.visitTypeInsn(Opcodes.INSTANCEOF, "java/util/List");
                mv.visitJumpInsn(Opcodes.IFEQ, notList);
                mv.visitVarInsn(Opcodes.ALOAD, rawSlot);
                mv.visitTypeInsn(Opcodes.CHECKCAST, "java/util/List");
                mv.visitJumpInsn(Opcodes.GOTO, haveList);
                mv.visitLabel(notList);
                mv.visitVarInsn(Opcodes.ALOAD, rawSlot);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                        "(Ljava/lang/Object;)Ljava/util/List;", true);
                mv.visitLabel(haveList);
                mv.visitVarInsn(Opcodes.ASTORE, listSlot);
                mv.visitVarInsn(Opcodes.ALOAD, listSlot);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I", true);
                emitNewArray(mv, component);
                mv.visitVarInsn(Opcodes.ASTORE, arrSlot);
                mv.visitInsn(Opcodes.ICONST_0);
                mv.visitVarInsn(Opcodes.ISTORE, idxSlot);
                Label loop = new Label();
                Label end = new Label();
                mv.visitLabel(loop);
                mv.visitVarInsn(Opcodes.ILOAD, idxSlot);
                mv.visitVarInsn(Opcodes.ALOAD, listSlot);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I", true);
                mv.visitJumpInsn(Opcodes.IF_ICMPGE, end);
                mv.visitVarInsn(Opcodes.ALOAD, arrSlot);
                mv.visitVarInsn(Opcodes.ILOAD, idxSlot);
                mv.visitVarInsn(Opcodes.ALOAD, listSlot);
                mv.visitVarInsn(Opcodes.ILOAD, idxSlot);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true);
                emitConvertValue(mv, implInternal, component, declared);
                mv.visitInsn(arrayStoreOpcode(component));
                mv.visitIincInsn(idxSlot, 1);
                mv.visitJumpInsn(Opcodes.GOTO, loop);
                mv.visitLabel(end);
            } else {
                mv.visitVarInsn(Opcodes.ALOAD, rawSlot);
                emitConvertValue(mv, implInternal, type, declared);
                mv.visitVarInsn(storeOpcode(type), targetSlot);
                nextSlot += AsmTypes.size(type);
            }
        }

        mv.visitTypeInsn(Opcodes.NEW, implInternal);
        mv.visitInsn(Opcodes.DUP);
        StringBuilder ctorDesc = new StringBuilder("(");
        for (int i = 0; i < members.size(); i++) {
            Type type = members.get(i).returnType();
            mv.visitVarInsn(AsmTypes.loadOpcode(type), convertedSlots[i]);
            ctorDesc.append(AsmTypes.descriptor(type));
        }
        ctorDesc.append(")V");
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, implInternal, "<init>", ctorDesc.toString(), false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    /**
     * Converts the value on the stack to {@code type}. An enum is known by the tag type, whose reader resolves it through
     * the class path too: the index holds only the classes being indexed, not a JDK or library enum.
     */
    private void emitConvertValue(MethodVisitor mv, String implInternal, Type type, @Nullable TagAttribute declared) {
        if (type.kind() == Type.Kind.PRIMITIVE) {
            switch (type.asPrimitiveType().primitive()) {
                case BOOLEAN -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Boolean");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false);
                }
                case CHAR -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Character");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Character", "charValue", "()C", false);
                }
                case BYTE -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "byteValue", "()B", false);
                }
                case SHORT -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "shortValue", "()S", false);
                }
                case INT -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "intValue", "()I", false);
                }
                case LONG -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "longValue", "()J", false);
                }
                case FLOAT -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "floatValue", "()F", false);
                }
                case DOUBLE -> {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Number");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "doubleValue", "()D", false);
                }
            }
            return;
        }
        String name = type.name().toString();
        if (name.equals("java.lang.Class")) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf",
                    "(Ljava/lang/Object;)Ljava/lang/String;", false);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, implInternal, "type",
                    "(Ljava/lang/String;)Ljava/lang/Class;", false);
            return;
        }
        ClassInfo info = index.getClassByName(type.name());
        boolean declaredEnum = declared != null && declared.type().kind() == AttributeType.Kind.ENUM;
        if (declaredEnum || (info != null && info.isEnum())) {
            String enumInternal = AsmTypes.internalName(type.name());
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf",
                    "(Ljava/lang/Object;)Ljava/lang/String;", false);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, enumInternal, "valueOf",
                    "(Ljava/lang/String;)L" + enumInternal + ";", false);
            return;
        }
        if (info != null && info.isAnnotation()) {
            need(info.name());
            String nestedImpl = AsmTypes.internalName(AsmTypes.tagImplBinaryName(info.name().toString()));
            String nestedAnn = AsmTypes.internalName(info.name());
            mv.visitTypeInsn(Opcodes.CHECKCAST, "java/util/Map");
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, nestedImpl, "of", "(Ljava/util/Map;)L" + nestedAnn + ";", false);
            return;
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf",
                "(Ljava/lang/Object;)Ljava/lang/String;", false);
    }

    private static void emitLiteralObject(MethodVisitor mv, Object value) {
        switch (value) {
            case String text -> mv.visitLdcInsn(text);
            case Boolean flag -> {
                mv.visitInsn(flag ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf",
                        "(Z)Ljava/lang/Boolean;", false);
            }
            case Long num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
            }
            case Byte num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Byte", "valueOf", "(B)Ljava/lang/Byte;", false);
            }
            case Short num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Short", "valueOf", "(S)Ljava/lang/Short;", false);
            }
            case Character character -> {
                AsmTypes.emitInt(mv, character);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Character", "valueOf",
                        "(C)Ljava/lang/Character;", false);
            }
            case Integer num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf",
                        "(I)Ljava/lang/Integer;", false);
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
                AsmTypes.emitInt(mv, list.size());
                mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
                for (int i = 0; i < list.size(); i++) {
                    mv.visitInsn(Opcodes.DUP);
                    AsmTypes.emitInt(mv, i);
                    emitLiteralObject(mv, Objects.requireNonNull(list.get(i)));
                    mv.visitInsn(Opcodes.AASTORE);
                }
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                        "([Ljava/lang/Object;)Ljava/util/List;", true);
            }
            case Map<?, ?> map -> {
                mv.visitTypeInsn(Opcodes.NEW, "java/util/LinkedHashMap");
                mv.visitInsn(Opcodes.DUP);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/LinkedHashMap", "<init>", "()V", false);
                map.forEach((k, v) -> {
                    mv.visitInsn(Opcodes.DUP);
                    emitLiteralObject(mv, k);
                    emitLiteralObject(mv, v);
                    mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "put",
                            "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true);
                    mv.visitInsn(Opcodes.POP);
                });
            }
            default -> mv.visitLdcInsn(String.valueOf(value));
        }
    }

    private static void emitTypeMethod(ClassWriter cw, String implInternal) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "type",
                "(Ljava/lang/String;)Ljava/lang/Class;", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "strip", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitVarInsn(Opcodes.ISTORE, 2);
        Label loop = new Label();
        Label afterLoop = new Label();
        mv.visitLabel(loop);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitLdcInsn("[]");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "endsWith", "(Ljava/lang/String;)Z", false);
        mv.visitJumpInsn(Opcodes.IFEQ, afterLoop);
        mv.visitIincInsn(2, 1);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "length", "()I", false);
        mv.visitInsn(Opcodes.ICONST_2);
        mv.visitInsn(Opcodes.ISUB);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "substring", "(II)Ljava/lang/String;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "strip", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        mv.visitJumpInsn(Opcodes.GOTO, loop);
        mv.visitLabel(afterLoop);
        // Resolve primitive or named class
        String[][] prims = {
                {"boolean", "java/lang/Boolean"}, {"byte", "java/lang/Byte"}, {"short", "java/lang/Short"},
                {"int", "java/lang/Integer"}, {"long", "java/lang/Long"}, {"char", "java/lang/Character"},
                {"float", "java/lang/Float"}, {"double", "java/lang/Double"}, {"void", "java/lang/Void"}
        };
        Label resolved = new Label();
        for (String[] entry : prims) {
            Label next = new Label();
            mv.visitLdcInsn(entry[0]);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false);
            mv.visitJumpInsn(Opcodes.IFEQ, next);
            mv.visitFieldInsn(Opcodes.GETSTATIC, entry[1], "TYPE", "Ljava/lang/Class;");
            mv.visitVarInsn(Opcodes.ASTORE, 3);
            mv.visitJumpInsn(Opcodes.GOTO, resolved);
            mv.visitLabel(next);
        }
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, implInternal, "named",
                "(Ljava/lang/String;)Ljava/lang/Class;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 3);
        mv.visitLabel(resolved);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitVarInsn(Opcodes.ISTORE, 4);
        Label dimLoop = new Label();
        Label dimDone = new Label();
        mv.visitLabel(dimLoop);
        mv.visitVarInsn(Opcodes.ILOAD, 4);
        mv.visitVarInsn(Opcodes.ILOAD, 2);
        mv.visitJumpInsn(Opcodes.IF_ICMPGE, dimDone);
        mv.visitVarInsn(Opcodes.ALOAD, 3);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/reflect/Array", "newInstance",
                "(Ljava/lang/Class;I)Ljava/lang/Object;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 3);
        mv.visitIincInsn(4, 1);
        mv.visitJumpInsn(Opcodes.GOTO, dimLoop);
        mv.visitLabel(dimDone);
        mv.visitVarInsn(Opcodes.ALOAD, 3);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitNamedMethod(ClassWriter cw, String implInternal) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "named",
                "(Ljava/lang/String;)Ljava/lang/Class;", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        Label loop = new Label();
        Label tryStart = new Label();
        Label tryEnd = new Label();
        Label catchHandler = new Label();
        mv.visitTryCatchBlock(tryStart, tryEnd, catchHandler, "java/lang/ClassNotFoundException");
        mv.visitLabel(loop);
        mv.visitLabel(tryStart);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(implInternal));
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getClassLoader",
                "()Ljava/lang/ClassLoader;", false);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Class", "forName",
                "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);
        mv.visitLabel(tryEnd);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitLabel(catchHandler);
        mv.visitVarInsn(Opcodes.ASTORE, 2);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitIntInsn(Opcodes.BIPUSH, '.');
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "lastIndexOf", "(I)I", false);
        mv.visitVarInsn(Opcodes.ISTORE, 3);
        Label hasDot = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 3);
        mv.visitJumpInsn(Opcodes.IFGE, hasDot);
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalArgumentException");
        mv.visitInsn(Opcodes.DUP);
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn("no class ");
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ALOAD, 2);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>",
                "(Ljava/lang/String;Ljava/lang/Throwable;)V", false);
        mv.visitInsn(Opcodes.ATHROW);
        mv.visitLabel(hasDot);
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitVarInsn(Opcodes.ILOAD, 3);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "substring", "(II)Ljava/lang/String;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitIntInsn(Opcodes.BIPUSH, '$');
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(C)Ljava/lang/StringBuilder;", false);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitVarInsn(Opcodes.ILOAD, 3);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IADD);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "substring", "(I)Ljava/lang/String;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);
        mv.visitJumpInsn(Opcodes.GOTO, loop);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitNewArray(MethodVisitor mv, Type component) {
        if (component.kind() == Type.Kind.PRIMITIVE) {
            int code = switch (component.asPrimitiveType().primitive()) {
                case BOOLEAN -> Opcodes.T_BOOLEAN;
                case CHAR -> Opcodes.T_CHAR;
                case BYTE -> Opcodes.T_BYTE;
                case SHORT -> Opcodes.T_SHORT;
                case INT -> Opcodes.T_INT;
                case LONG -> Opcodes.T_LONG;
                case FLOAT -> Opcodes.T_FLOAT;
                case DOUBLE -> Opcodes.T_DOUBLE;
            };
            mv.visitIntInsn(Opcodes.NEWARRAY, code);
        } else {
            mv.visitTypeInsn(Opcodes.ANEWARRAY, AsmTypes.erasedInternal(component));
        }
    }

    private static int arrayStoreOpcode(Type component) {
        if (component.kind() != Type.Kind.PRIMITIVE) {
            return Opcodes.AASTORE;
        }
        return switch (component.asPrimitiveType().primitive()) {
            case BOOLEAN, BYTE -> Opcodes.BASTORE;
            case CHAR -> Opcodes.CASTORE;
            case SHORT -> Opcodes.SASTORE;
            case INT -> Opcodes.IASTORE;
            case LONG -> Opcodes.LASTORE;
            case FLOAT -> Opcodes.FASTORE;
            case DOUBLE -> Opcodes.DASTORE;
        };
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

    private static String arrayEqualsDesc(Type component) {
        if (component.kind() == Type.Kind.PRIMITIVE) {
            String d = "[" + AsmTypes.descriptor(component);
            return "(" + d + d + ")Z";
        }
        return "([Ljava/lang/Object;[Ljava/lang/Object;)Z";
    }

    private static String arrayHashDesc(Type component) {
        if (component.kind() == Type.Kind.PRIMITIVE) {
            return "([" + AsmTypes.descriptor(component) + ")I";
        }
        return "([Ljava/lang/Object;)I";
    }

    private static String arrayToStringDesc(Type component) {
        if (component.kind() == Type.Kind.PRIMITIVE) {
            return "([" + AsmTypes.descriptor(component) + ")Ljava/lang/String;";
        }
        return "([Ljava/lang/Object;)Ljava/lang/String;";
    }
}
