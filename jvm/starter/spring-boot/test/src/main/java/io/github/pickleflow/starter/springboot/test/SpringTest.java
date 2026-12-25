package io.github.pickleflow.starter.springboot.test;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestContextManager;
import org.springframework.test.context.support.DirtiesContextBeforeModesTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * One scope run as a Spring test: before it runs, Spring's test execution listeners see the test class start, an
 * instance of it prepared, and a test method begin and execute; when it ends, the same in reverse, told how it ended.
 * {@code @Sql}, {@code @MockitoBean} and mock resets, {@code @RecordApplicationEvents} and the request scope of web
 * tests then work for a scope as for a test method.
 *
 * <p>The test method is a stand-in without annotations, so what applies is what the test class declares. A test class
 * that cannot be instantiated, an interface or an abstract class carrying annotations only, gets the test class
 * callbacks alone. {@code @DirtiesContext} stays with {@link SpringTestConfigurer}, which closes a context only when
 * no scope uses it: Spring's own listeners for it are left out.</p>
 *
 * <p>The callbacks of one scope run on the thread that opened and closes it, as Spring keeps a test's state per
 * thread.</p>
 */
final class SpringTest {

    /** The test method Spring's listeners see: none of its own annotations, so the test class's apply. */
    private static final Method TEST_METHOD;

    static {
        try {
            TEST_METHOD = StandIn.class.getDeclaredMethod("scope");
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final TestContextManager manager;
    private final ConfigurationScope scope;
    private @Nullable Object instance;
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
     * @param context   the test's application context
     * @param testClass the test class
     */
    void start(ConfigurableApplicationContext context, Class<?> testClass) {
        manager.getTestExecutionListeners().removeIf(listener ->
                listener instanceof DirtiesContextTestExecutionListener
                        || listener instanceof DirtiesContextBeforeModesTestExecutionListener);
        try {
            manager.beforeTestClass();
            classStarted = true;
            if (!instantiable(testClass)) {
                return;
            }
            Object created = context.getAutowireCapableBeanFactory()
                    .autowire(testClass, AutowireCapableBeanFactory.AUTOWIRE_CONSTRUCTOR, false);
            manager.prepareTestInstance(created);
            instance = created;
            methodStarted = true;
            manager.beforeTestMethod(created, TEST_METHOD);
            executionStarted = true;
            manager.beforeTestExecution(created, TEST_METHOD);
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
                manager.afterTestExecution(created, TEST_METHOD, failure);
            } catch (Throwable e) {
                seen = ScopedLifetimeSupport.recordFailure(seen, e);
            }
        }
        if (methodStarted && created != null) {
            try {
                manager.afterTestMethod(created, TEST_METHOD, failure);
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
