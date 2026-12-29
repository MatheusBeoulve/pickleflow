package io.github.pickleflow.starter.springboot.test.internal;

import org.springframework.asm.ClassWriter;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Makes a test class's stand-in test method: a method of no annotations, declared by a subclass of the test class
 * defined for it, which has no constructor and is never instantiated. Spring's listeners reading what the test
 * method's class declares then find what the test class declares, through its superclass.
 */
final class StandIns {

    /** The name of the stand-in method, which no test class declares. */
    static final String METHOD = "pickleflow$scenario";

    private StandIns() {}

    /**
     * @param testClass the test class
     * @param fallback  the stand-in for a test class no subclass can be made of: final, sealed, or not open to this
     *                  module
     * @return the test class's stand-in, else {@code fallback}
     */
    static Method of(Class<?> testClass, Method fallback) {
        if (Modifier.isFinal(testClass.getModifiers()) || testClass.isSealed() || testClass.isInterface()
                || testClass.isHidden()) {
            return fallback;
        }
        try {
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(testClass, MethodHandles.lookup());
            Class<?> subclass = lookup.defineClass(subclass(testClass));
            return subclass.getDeclaredMethod(METHOD);
        } catch (IllegalAccessException | NoSuchMethodException | LinkageError e) {
            return fallback;
        }
    }

    private static byte[] subclass(Class<?> testClass) {
        String superName = testClass.getName().replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, superName + "$$PickleFlowScenario", null,
                superName, null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, METHOD, "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
