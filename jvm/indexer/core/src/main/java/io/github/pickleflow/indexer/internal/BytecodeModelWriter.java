package io.github.pickleflow.indexer.internal;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * Writes Gherkin model values, such as the features a {@code FeatureSource} read when compiling, as bytecode that
 * builds them again in the generated specification.
 *
 * <p>A JVM method holds at most 64 KiB of code and a constant string at most 65535 bytes, and a feature may be larger
 * than either. So a value too large to build in place is built by a helper method of its own, a list too long for one
 * method is filled by several, and a long string is joined from pieces. Only the class's constant pool still bounds
 * what fits: the caller reports a class too large.</p>
 */
final class BytecodeModelWriter {

    /** A value costing more than this, in estimated bytes of code, is built by a helper method of its own. */
    static final int OUTLINE_COST = 1_000;
    /** The most code, in estimated bytes, one method gets: well below the JVM's 65535 for the estimate's slack. */
    static final int METHOD_BUDGET = 16_000;
    /** The most chars of one string constant: three bytes each at worst in a class file, well below 65535. */
    static final int STRING_PIECE = 16_000;

    private static final int CALL_COST = 6;

    private static final ClassValue<RecordComponent[]> RECORD_COMPONENTS = new ClassValue<>() {
        @Override
        protected RecordComponent[] computeValue(Class<?> type) {
            return type.getRecordComponents();
        }
    };

    private final ClassWriter cw;
    private final String owner;
    private final IdentityHashMap<Object, Integer> costs = new IdentityHashMap<>();
    private int helpers;

    /**
     * @param cw    the class being written
     * @param owner its internal name, which the helper methods are added to
     */
    BytecodeModelWriter(ClassWriter cw, String owner) {
        this.cw = cw;
        this.owner = owner;
    }

    /**
     * Pushes {@code value} on the stack.
     *
     * @param mv           the method being written
     * @param value        the value
     * @param expectedType the type the value is used as
     */
    void emit(MethodVisitor mv, @Nullable Object value, Class<?> expectedType) {
        if (value == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
            return;
        }
        if (expectedType.isPrimitive()) {
            emitPrimitive(mv, value, expectedType);
            return;
        }
        if ((value instanceof List<?> || value instanceof Map<?, ?> || value instanceof Record)
                && cost(value) > OUTLINE_COST) {
            outline(mv, value);
            return;
        }
        emitInPlace(mv, value);
    }

    /** Estimates the bytes of code building {@code value} in place, its large parts built by helper methods. */
    int cost(@Nullable Object value) {
        if (value == null) {
            return 1;
        }
        Integer known = costs.get(value);
        if (known != null) {
            return known;
        }
        int cost = switch (value) {
            case String text -> text.length() > STRING_PIECE ? 10 + 8 * (text.length() / STRING_PIECE + 1) : 3;
            case List<?> list -> {
                int sum = 12;
                for (Object element : list) {
                    sum += 6 + partCost(element);
                }
                yield sum;
            }
            case Map<?, ?> map -> {
                int sum = 12;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    sum += 12 + partCost(entry.getKey()) + partCost(entry.getValue());
                }
                yield sum;
            }
            case Record record -> {
                int sum = 10;
                for (RecordComponent component : RECORD_COMPONENTS.get(record.getClass())) {
                    sum += 3 + partCost(read(record, component));
                }
                yield sum;
            }
            default -> 10;
        };
        costs.put(value, cost);
        return cost;
    }

    /** What a part of a value costs its parent: a call when it is built by a helper. */
    private int partCost(@Nullable Object part) {
        int cost = cost(part);
        return (part instanceof List<?> || part instanceof Map<?, ?> || part instanceof Record)
                && cost > OUTLINE_COST ? CALL_COST : cost;
    }

    /** Builds {@code value} in a helper method returning it, and calls it. */
    private void outline(MethodVisitor mv, Object value) {
        String returnType = switch (value) {
            case List<?> ignored -> "Ljava/util/List;";
            case Map<?, ?> ignored -> "Ljava/util/Map;";
            default -> Type.getDescriptor(value.getClass());
        };
        String name = "model$" + helpers++;
        MethodVisitor helper = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                name, "()" + returnType, null, null);
        helper.visitCode();
        emitInPlace(helper, value);
        helper.visitInsn(Opcodes.ARETURN);
        helper.visitMaxs(0, 0);
        helper.visitEnd();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, "()" + returnType, false);
    }

    private void emitInPlace(MethodVisitor mv, Object value) {
        switch (value) {
            case String text -> emitString(mv, text);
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
                emitString(mv, uri.toString());
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/net/URI", "create",
                        "(Ljava/lang/String;)Ljava/net/URI;", false);
            }
            case Enum<?> constant -> {
                String enumOwner = Type.getInternalName(constant.getDeclaringClass());
                mv.visitFieldInsn(Opcodes.GETSTATIC, enumOwner, constant.name(), "L" + enumOwner + ";");
            }
            case List<?> list -> emitList(mv, list);
            case Map<?, ?> map -> emitMap(mv, map);
            case Record record -> emitRecord(mv, record);
            default -> throw new IllegalArgumentException(
                    "a value PickleFlow cannot write: " + value + " (" + value.getClass().getName() + ")");
        }
    }

    /** A string, joined from pieces when it is too long for one constant. */
    private static void emitString(MethodVisitor mv, String text) {
        if (text.length() <= STRING_PIECE) {
            mv.visitLdcInsn(text);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, text.length());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(I)V", false);
        for (int start = 0; start < text.length(); start += STRING_PIECE) {
            mv.visitLdcInsn(text.substring(start, Math.min(text.length(), start + STRING_PIECE)));
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        }
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString",
                "()Ljava/lang/String;", false);
    }

    private void emitList(MethodVisitor mv, List<?> list) {
        if (list.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        if (cost(list) <= METHOD_BUDGET) {
            AsmTypes.emitInt(mv, list.size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
            for (int i = 0; i < list.size(); i++) {
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                emit(mv, list.get(i), Object.class);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, list.size());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "(I)V", false);
        for (List<?> chunk : chunks(list, element -> 6 + partCost(element))) {
            String name = "model$" + helpers++;
            MethodVisitor filler = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                    name, "(Ljava/util/ArrayList;)V", null, null);
            filler.visitCode();
            for (Object element : chunk) {
                filler.visitVarInsn(Opcodes.ALOAD, 0);
                emit(filler, element, Object.class);
                filler.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/ArrayList", "add",
                        "(Ljava/lang/Object;)Z", false);
                filler.visitInsn(Opcodes.POP);
            }
            filler.visitInsn(Opcodes.RETURN);
            filler.visitMaxs(0, 0);
            filler.visitEnd();
            mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, "(Ljava/util/ArrayList;)V", false);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "copyOf",
                "(Ljava/util/Collection;)Ljava/util/List;", true);
    }

    /** {@code items} cut into runs that each fit one method, by what each costs. */
    private static <T> List<List<T>> chunks(List<T> items, ToIntFunction<T> cost) {
        List<List<T>> chunks = new ArrayList<>();
        int start = 0;
        int spent = 0;
        for (int i = 0; i < items.size(); i++) {
            int itemCost = cost.applyAsInt(items.get(i));
            if (i > start && spent + itemCost > METHOD_BUDGET) {
                chunks.add(items.subList(start, i));
                start = i;
                spent = 0;
            }
            spent += itemCost;
        }
        chunks.add(items.subList(start, items.size()));
        return chunks;
    }

    private void emitMap(MethodVisitor mv, Map<?, ?> map) {
        if (map.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "of", "()Ljava/util/Map;", true);
            return;
        }
        List<Map.Entry<?, ?>> entries = new ArrayList<>(map.entrySet());
        if (cost(map) > METHOD_BUDGET) {
            mv.visitTypeInsn(Opcodes.NEW, "java/util/HashMap");
            mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/HashMap", "<init>", "()V", false);
            for (List<Map.Entry<?, ?>> chunk : chunks(entries,
                    entry -> 12 + partCost(entry.getKey()) + partCost(entry.getValue()))) {
                String name = "model$" + helpers++;
                MethodVisitor filler = cw.visitMethod(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                        name, "(Ljava/util/HashMap;)V", null, null);
                filler.visitCode();
                for (Map.Entry<?, ?> entry : chunk) {
                    filler.visitVarInsn(Opcodes.ALOAD, 0);
                    emit(filler, entry.getKey(), Object.class);
                    emit(filler, entry.getValue(), Object.class);
                    filler.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/HashMap", "put",
                            "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false);
                    filler.visitInsn(Opcodes.POP);
                }
                filler.visitInsn(Opcodes.RETURN);
                filler.visitMaxs(0, 0);
                filler.visitEnd();
                mv.visitInsn(Opcodes.DUP);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, "(Ljava/util/HashMap;)V", false);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "copyOf",
                    "(Ljava/util/Map;)Ljava/util/Map;", true);
            return;
        }
        AsmTypes.emitInt(mv, entries.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/util/Map$Entry");
        for (int i = 0; i < entries.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            emit(mv, entries.get(i).getKey(), Object.class);
            emit(mv, entries.get(i).getValue(), Object.class);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "entry",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map$Entry;", true);
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "ofEntries",
                "([Ljava/util/Map$Entry;)Ljava/util/Map;", true);
    }

    private void emitRecord(MethodVisitor mv, Record record) {
        Class<?> type = Objects.requireNonNull(record.getClass());
        String internal = Type.getInternalName(type);
        RecordComponent[] components = RECORD_COMPONENTS.get(type);
        Type[] argTypes = new Type[components.length];
        mv.visitTypeInsn(Opcodes.NEW, internal);
        mv.visitInsn(Opcodes.DUP);
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            Class<?> componentType = component.getType();
            argTypes[i] = Type.getType(componentType);
            Object componentValue = read(record, component);
            emit(mv, componentValue, componentType);
            if (!componentType.isPrimitive() && componentValue != null && componentType != Object.class
                    && !componentType.isAssignableFrom(componentValue.getClass())) {
                mv.visitTypeInsn(Opcodes.CHECKCAST, Type.getInternalName(componentType));
            }
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, internal, "<init>",
                Type.getMethodDescriptor(Type.VOID_TYPE, argTypes), false);
    }

    private static @Nullable Object read(Record record, RecordComponent component) {
        try {
            return component.getAccessor().invoke(record);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalArgumentException("cannot read " + component.getName() + " of " + record, e);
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
        } else if (expectedType == long.class || expectedType == float.class || expectedType == double.class) {
            mv.visitLdcInsn(value);
        } else {
            throw new IllegalArgumentException("unsupported primitive: " + expectedType);
        }
    }
}
