package io.github.pickleflow.starter.springboot.test.internal;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import org.jspecify.annotations.Nullable;
import org.springframework.test.context.TestContextManager;
import org.springframework.test.context.support.DirtiesContextBeforeModesTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.function.Supplier;

/**
 * One scope run as a Spring test: before it runs, Spring's test execution listeners see the test class start, the
 * scope's glue object of the test class prepared as the test instance, and a test method begin and execute; when it
 * ends, the same in reverse, told how it ended.
 * {@code @Sql}, {@code @MockitoBean} and mock resets, {@code @RecordApplicationEvents} and the request scope of web
 * tests then work for a scope as for a test method.
 *
 * <p>The test method is a stand-in without annotations, declared by a subclass of the test class made for it, so what
 * applies is what the test class declares. A test class
 * that cannot be instantiated, an interface or an abstract class carrying annotations only, gets the test class
 * callbacks alone. {@code @DirtiesContext} stays with {@link SpringTestConfigurer}, which closes a context only when
 * no scope uses it: Spring's own listeners for it are left out.</p>
 *
 * <p>The callbacks of one scope run on the thread that opened and closes it, as Spring keeps a test's state per
 * thread.</p>
 */
final class SpringTest {

    /** The test method Spring's listeners see when the test class has no stand-in of its own. */
    private static final Method SHARED_STAND_IN;

    static {
        try {
            SHARED_STAND_IN = StandIn.class.getDeclaredMethod("scope");
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * Each test class's stand-in test method, declared by a subclass made for it alone: Spring's listeners that read
     * what a test method's class declares, such as the transaction listener's {@code @Transactional}, then read what
     * the test class declares, as for a test method the test class declares.
     */
    private static final ClassValue<Method> STAND_INS = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> testClass) {
            return StandIns.of(testClass, SHARED_STAND_IN);
        }
    };

    private final TestContextManager manager;
    private final ConfigurationScope scope;
    private @Nullable Object instance;
    private Method testMethod = SHARED_STAND_IN;
    private boolean classStarted;
    private boolean methodStarted;
    private boolean executionStarted;

    SpringTest(TestContextManager manager, ConfigurationScope scope) {
        this.manager = manager;
        this.scope = scope;
    }

    /**
     * Starts the test; what started is finished by {@link #finish(Throwable)} even when a later step fails.
     *
     * @param testClass    the test class
     * @param testInstance makes the test class's glue object of the scope, which Spring prepares as the test instance
     */
    void start(Class<?> testClass, Supplier<Object> testInstance) {
        manager.getTestExecutionListeners().removeIf(listener ->
                listener instanceof DirtiesContextTestExecutionListener
                        || listener instanceof DirtiesContextBeforeModesTestExecutionListener);
        try {
            manager.beforeTestClass();
            classStarted = true;
            if (!instantiable(testClass)) {
                return;
            }
            testMethod = STAND_INS.get(testClass);
            Object created = testInstance.get();
            manager.prepareTestInstance(created);
            instance = created;
            methodStarted = true;
            manager.beforeTestMethod(created, testMethod);
            executionStarted = true;
            manager.beforeTestExecution(created, testMethod);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Spring test listeners failed starting " + testClass.getName(), e);
        }
    }

    /**
     * Finishes what {@link #start} started, telling the listeners what ended the scope.
     *
     * @param first the failure closing the lifetime met so far, or {@code null}
     * @return {@code first}, or the first failure of a listener when there was none, the others suppressed into it
     */
    @Nullable Throwable finish(@Nullable Throwable first) {
        Throwable failure = scope.failure();
        Throwable seen = first;
        Object created = instance;
        if (executionStarted && created != null) {
            try {
                manager.afterTestExecution(created, testMethod, failure);
            } catch (Throwable e) {
                seen = ScopedLifetimeSupport.recordFailure(seen, e);
            }
        }
        if (methodStarted && created != null) {
            try {
                manager.afterTestMethod(created, testMethod, failure);
            } catch (Throwable e) {
                seen = ScopedLifetimeSupport.recordFailure(seen, e);
            }
        }
        if (classStarted) {
            try {
                manager.afterTestClass();
            } catch (Throwable e) {
                seen = ScopedLifetimeSupport.recordFailure(seen, e);
            }
        }
        return seen;
    }

    private static boolean instantiable(Class<?> testClass) {
        if (testClass.isInterface() || Modifier.isAbstract(testClass.getModifiers())
                || (testClass.isMemberClass() && !Modifier.isStatic(testClass.getModifiers()))) {
            return false;
        }
        for (Constructor<?> constructor : testClass.getDeclaredConstructors()) {
            if (!constructor.isSynthetic()) {
                return true;
            }
        }
        return false;
    }

    /** Holds the stand-in test method. */
    private static final class StandIn {
        private StandIn() {}

        @SuppressWarnings("unused") // read reflectively, as the test method
        static void scope() {}
    }
}
