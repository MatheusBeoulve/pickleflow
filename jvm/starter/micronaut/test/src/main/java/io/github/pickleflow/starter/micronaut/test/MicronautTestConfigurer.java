package io.github.pickleflow.starter.micronaut.test;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.micronaut.MicronautConfiguration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import io.github.pickleflow.starter.micronaut.MicronautContextConfigurer;
import io.micronaut.aop.InterceptedProxy;
import io.micronaut.context.ApplicationContext;
import io.micronaut.inject.FieldInjectionPoint;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.annotation.MicronautTestValue;
import io.micronaut.test.context.TestContext;
import io.micronaut.test.extensions.AbstractMicronautExtension;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link Configurer} running each scope it configures as a test of a {@code @MicronautTest} class: the scope gets the
 * application context Micronaut Test builds for that class, and Micronaut Test's listeners see the scope as one test
 * method, so what a {@code @MicronautTest} class declares applies to the scope as to a test.
 *
 * <p>The context is the one Micronaut Test builds: the environments of the annotation, {@code test} when it names
 * none, its packages, application class, property sources and context builder, the class's {@code @Property}
 * annotations, the properties a {@link TestPropertyProvider} test class gives, and the {@code @MockBean} factory
 * methods of the class replacing the beans they mock. With {@code startApplication}, the embedded application, such
 * as an HTTP server, starts with the context.</p>
 *
 * <p>For each scope, an instance of the test class is made and injected as for a test, its mocks in place, and is
 * the scope's object of the test class: the glue of the test class, and what other glue of the scope takes. Micronaut
 * Test's listeners see a test method begin and execute; when the scope ends, the same in reverse, told how the scope ended.
 * Micronaut Data's test transactions thus wrap the scope and are rolled back after it unless the annotation sets
 * {@code rollback = false}, and {@code @Sql} scripts run around it. The test method is a stand-in without
 * annotations, and the listeners run on the thread that opens and closes the scope, holding a transaction there for
 * the scope's steps: Micronaut Test's method interceptors are not used, so a transaction manager that cannot start a
 * transaction outside a test method, a reactive one, fails the scope.</p>
 *
 * <p>Micronaut Test runs one test of a class at a time on its context, and its listeners keep the test they are in:
 * a context serves one scope at a time here too. Scopes of one test class running together each get a context of
 * their own, built alike; a context is kept after its scope for the next of the run, and closes when the run ends,
 * Micronaut Test's listeners seeing its test class end, or on {@link #clearCache()}. With
 * {@code rebuildContext}, each scope gets a fresh context, closed when the scope ends.</p>
 *
 * <p>Glue and {@link Configuration} work as with {@link MicronautContextConfigurer}: beans come from the context,
 * glue that is no bean is made for the scope, and configuration reads the context's environment first. Mocks belong
 * on the test class alone, as Micronaut Test reads them there: the scope fails when it asks for other glue declaring
 * {@code @MockBean}.</p>
 *
 * @see MicronautScenarios
 */
public final class MicronautTestConfigurer implements ContextConfigurer {

    /** Hands the cache's release to a run: the contexts it keeps for later scopes close when the run ends. */
    private static final AutoCloseable RELEASE_AT_RUN_END = MicronautTestConfigurer::clearCache;
    private static final Object POOL_LOCK = new Object();
    /** The started contexts no scope uses, by test class, the most recently given back first. */
    private static final Map<Class<?>, Deque<TestApplication>> IDLE = new HashMap<>();
    /** Counts {@link #clearCache()} calls, so a context in use while the cache cleared closes when given back. */
    private static long generation;

    private final Class<?> testClass;
    private final MicronautTestValue value;

    /**
     * Creates a configurer running scopes as tests of {@code testClass}, as {@link #of(Class)} does: the constructor
     * a glue dialect binds a class with.
     *
     * @param testClass a class annotated with {@code @MicronautTest}, compiled with Micronaut's annotation processor
     * @throws IllegalArgumentException when {@code testClass} is not annotated with {@code @MicronautTest}
     */
    public MicronautTestConfigurer(Class<?> testClass) {
        this.testClass = Objects.requireNonNull(testClass, "testClass");
        this.value = testValue(testClass);
    }

    /**
     * Creates a configurer running scopes as tests of {@code testClass}.
     *
     * @param testClass a class annotated with {@code @MicronautTest}, compiled with Micronaut's annotation processor
     * @return new Micronaut test configurer
     * @throws IllegalArgumentException when {@code testClass} is not annotated with {@code @MicronautTest}
     */
    public static MicronautTestConfigurer of(Class<?> testClass) {
        return new MicronautTestConfigurer(testClass);
    }

    /**
     * Closes the contexts no scope uses, after Micronaut Test's listeners see their test classes end; a context a
     * scope uses closes when the scope ends.
     */
    public static void clearCache() {
        List<TestApplication> idle = new ArrayList<>();
        synchronized (POOL_LOCK) {
            generation++;
            IDLE.values().forEach(idle::addAll);
            IDLE.clear();
        }
        Throwable first = null;
        for (TestApplication application : idle) {
            try {
                application.stop();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        ScopedLifetimeSupport.rethrowIfFailed(first, "Failed clearing Micronaut test contexts");
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        // the contexts kept for later scopes of the run close when it ends; handed once per run however often
        scope.onRunEnd(RELEASE_AT_RUN_END);
        TestApplication application = lease();
        ScopeTest test = new ScopeTest(application, scope);
        try {
            test.start();
        } catch (RuntimeException | Error e) {
            // what ending the test meets is suppressed into e, which finish returns
            Throwable seen = Objects.requireNonNull(test.finish(e));
            try {
                giveBack(application);
            } catch (RuntimeException | Error closing) {
                seen.addSuppressed(closing);
            }
            throw e;
        }
        Lifetime lifetime = MicronautContextConfigurer.bindContext(scope, application.context(), this::refuseMocks,
                () -> {
                    Throwable seen = test.finish(null);
                    try {
                        giveBack(application);
                    } catch (RuntimeException | Error e) {
                        seen = ScopedLifetimeSupport.recordFailure(seen, e);
                    }
                    ScopedLifetimeSupport.rethrowIfFailed(seen, "Failed ending Micronaut test " + testClass.getName());
                });
        Object instance = test.instance();
        if (instance != null) {
            try {
                addAs(lifetime, testClass, instance);
            } catch (RuntimeException | Error e) {
                try {
                    lifetime.close();
                } catch (RuntimeException | Error closing) {
                    e.addSuppressed(closing);
                }
                throw e;
            }
        }
    }

    /** Makes the test instance the scope's object of the test class: its glue, and what other glue takes. */
    private static <T> void addAs(Lifetime lifetime, Class<T> type, Object instance) {
        lifetime.addInstance(type, type.cast(instance));
    }

    /**
     * Refuses glue declaring {@code @MockBean}, as Micronaut Test reads mocks from the test class alone: the scope's
     * context is the one built for the test class, so a mock declared elsewhere would replace nothing.
     */
    private void refuseMocks(Class<?> type) {
        if (type.isAssignableFrom(testClass)) {
            return;
        }
        String mock = MOCK_DECLARED.get(type);
        if (!mock.isEmpty()) {
            throw new IllegalStateException("@MockBean on " + mock + " has no effect: Micronaut Test reads mocks "
                    + "from the class describing the scenario's context alone, " + testClass.getName()
                    + "; declare it there and take the bean through " + type.getSimpleName() + "'s constructor");
        }
    }

    /** Takes an idle context of the test class, or starts one when none is idle, for this scope alone. */
    private TestApplication lease() {
        long leased;
        synchronized (POOL_LOCK) {
            leased = generation;
            Deque<TestApplication> idle = value.rebuildContext() ? null : IDLE.get(testClass);
            TestApplication ready = idle != null ? idle.pollFirst() : null;
            if (ready != null) {
                ready.leasedIn = leased;
                return ready;
            }
        }
        TestApplication started = new TestApplication(testClass);
        started.leasedIn = leased;
        started.start(value);
        return started;
    }

    /** Keeps a context for the next scope of its test class, or closes it when it is not to be reused. */
    private void giveBack(TestApplication application) {
        synchronized (POOL_LOCK) {
            if (!value.rebuildContext() && application.leasedIn == generation && application.isRunning()) {
                IDLE.computeIfAbsent(testClass, key -> new ArrayDeque<>()).addFirst(application);
                return;
            }
        }
        application.stop();
    }

    private static MicronautTestValue testValue(Class<?> testClass) {
        MicronautTest test = findMicronautTest(testClass);
        if (test == null) {
            throw new IllegalArgumentException(
                    "Micronaut test configuration needs a class annotated with @MicronautTest: " + testClass.getName());
        }
        return new MicronautTestValue(
                test.application(),
                test.environments(),
                test.packages(),
                test.propertySources(),
                test.rollback(),
                test.transactional(),
                test.rebuildContext(),
                test.contextBuilder(),
                test.transactionMode(),
                test.startApplication(),
                test.resolveParameters());
    }

    /** Finds {@code @MicronautTest} on the class, its superclasses, or as a meta-annotation of an annotation on it. */
    private static @Nullable MicronautTest findMicronautTest(Class<?> testClass) {
        MicronautTest direct = testClass.getAnnotation(MicronautTest.class);
        if (direct != null) {
            return direct;
        }
        for (Annotation annotation : testClass.getAnnotations()) {
            MicronautTest meta = annotation.annotationType().getAnnotation(MicronautTest.class);
            if (meta != null) {
                return meta;
            }
        }
        return null;
    }

    /** The first method or field of a class declaring {@code @MockBean}, as {@code Class.member}, or empty. */
    private static final ClassValue<String> MOCK_DECLARED = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (method.isAnnotationPresent(MockBean.class)) {
                        return current.getName() + "." + method.getName() + "()";
                    }
                }
                for (Field field : current.getDeclaredFields()) {
                    if (field.isAnnotationPresent(MockBean.class)) {
                        return current.getName() + "." + field.getName();
                    }
                }
            }
            return "";
        }
    };

    private static boolean instantiable(Class<?> testClass) {
        return !testClass.isInterface() && !Modifier.isAbstract(testClass.getModifiers())
                && !(testClass.isMemberClass() && !Modifier.isStatic(testClass.getModifiers()));
    }

    /** One started Micronaut Test context of a test class, with the listeners and mocks Micronaut Test keeps on it. */
    private static final class TestApplication extends AbstractMicronautExtension<Class<?>> {
        private final Class<?> testClass;
        /** The {@link #generation} when the context was last leased; read and written under {@link #POOL_LOCK}. */
        private long leasedIn;
        private boolean classStarted;

        private TestApplication(Class<?> testClass) {
            this.testClass = testClass;
        }

        ApplicationContext context() {
            return applicationContext;
        }

        boolean isRunning() {
            return applicationContext != null && applicationContext.isRunning();
        }

        /** Starts the context as Micronaut Test does before the tests of a class, and tells the listeners so. */
        void start(MicronautTestValue value) {
            try {
                beforeClass(testClass, testClass, value);
                if (!applicationContext.containsBean(Configuration.class)) {
                    applicationContext.registerSingleton(Configuration.class,
                            MicronautConfiguration.of(applicationContext.getEnvironment()));
                }
                requireTestBean();
                classStarted = true;
                beforeTestClass(classContext());
            } catch (Exception e) {
                IllegalStateException failure = e instanceof IllegalStateException ise ? ise
                        : new IllegalStateException("Failed starting the Micronaut test context of "
                        + testClass.getName(), e);
                try {
                    stop();
                } catch (RuntimeException | Error closing) {
                    failure.addSuppressed(closing);
                }
                throw failure;
            }
        }

        /** Tells the listeners the class ended, as Micronaut Test does after its tests, and closes the context. */
        void stop() {
            Throwable first = null;
            if (classStarted) {
                classStarted = false;
                try {
                    afterTestClass(classContext());
                } catch (Throwable e) {
                    first = e;
                }
            }
            try {
                afterClass(testClass);
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
            ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing the Micronaut test context of "
                    + testClass.getName());
        }

        /** Fails as Micronaut Test fails or disables a test whose class is no bean of the context. */
        private void requireTestBean() {
            if (specDefinition != null) {
                return;
            }
            if (!isTestSuiteBeanPresent(testClass)) {
                throw new IllegalStateException(MISCONFIGURED_MESSAGE.strip() + ": " + testClass.getName());
            }
            throw new IllegalStateException(DISABLED_MESSAGE + ": " + testClass.getName());
        }

        /** Makes a test instance for a scope, injected and with its mocks aligned, as before a test method. */
        @Nullable Object newTestInstance() {
            if (!instantiable(testClass)) {
                return null;
            }
            Object instance = applicationContext.createBean(testClass);
            beforeEach(testClass, instance, null, List.of());
            return instance;
        }

        void endTest() throws Exception {
            afterEach(testClass);
        }

        private TestContext classContext() {
            return new TestContext(applicationContext, testClass, null, null, null, testClass.getSimpleName(), false);
        }

        TestContext testContext(@Nullable Object instance, String name, @Nullable Throwable failure) {
            return new TestContext(applicationContext, testClass, StandIn.TEST_METHOD, instance, failure, name,
                    false);
        }

        @Override
        protected void resolveTestProperties(Class<?> context, MicronautTestValue testAnnotationValue,
                                             Map<String, Object> testProperties) {
            Object provider;
            try {
                Constructor<?> constructor = testClass.getDeclaredConstructor();
                constructor.setAccessible(true);
                provider = constructor.newInstance();
            } catch (NoSuchMethodException | InstantiationException | IllegalAccessException e) {
                throw new IllegalStateException("A TestPropertyProvider test class needs a no-argument constructor: "
                        + testClass.getName(), e);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException("Failed making " + testClass.getName() + " for its test properties",
                        e.getCause());
            }
            Map<String, String> properties = ((TestPropertyProvider) provider).getProperties();
            if (properties != null) {
                testProperties.putAll(properties);
            }
        }

        @Override
        protected void alignMocks(Class<?> context, Object instance) {
            if (specDefinition == null) {
                return;
            }
            for (FieldInjectionPoint<?, ?> injected : specDefinition.getInjectedFields()) {
                if (applicationContext.resolveMetadata(injected.getType())
                        .isAnnotationPresent(MockBean.class)) {
                    Class<?> declaring = injected.getDeclaringBean().getBeanType();
                    try {
                        Field field = declaring.getDeclaredField(injected.getName());
                        field.setAccessible(true);
                        if (field.get(instance) instanceof InterceptedProxy<?> proxy) {
                            field.set(instance, proxy.interceptedTarget());
                        }
                    } catch (NoSuchFieldException | IllegalAccessException e) {
                        throw new IllegalStateException("Failed aligning the mock in field " + injected.getName()
                                + " of " + declaring.getName(), e);
                    }
                }
            }
        }
    }

    /** One scope run as a test: what {@link #start()} starts, {@link #finish(Throwable)} ends in reverse. */
    private static final class ScopeTest {
        private final TestApplication application;
        private final ConfigurationScope scope;
        private @Nullable Object instance;
        private boolean eachStarted;
        private boolean methodStarted;
        private boolean executionStarted;

        private ScopeTest(TestApplication application, ConfigurationScope scope) {
            this.application = application;
            this.scope = scope;
        }

        private String name() {
            return scope.node().descriptor().name();
        }

        @Nullable Object instance() {
            return instance;
        }

        void start() {
            try {
                eachStarted = true;
                instance = application.newTestInstance();
                methodStarted = true;
                application.beforeTestMethod(application.testContext(instance, name(), null));
                executionStarted = true;
                application.beforeTestExecution(application.testContext(instance, name(), null));
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Micronaut test listeners failed starting " + name(), e);
            }
        }

        /**
         * Ends what {@link #start()} started, telling the listeners how the scope ended.
         *
         * @param first the failure met so far, or {@code null}
         * @return {@code first}, or the first failure of a listener when there was none, the others suppressed into it
         */
        @Nullable Throwable finish(@Nullable Throwable first) {
            Throwable failure = first != null ? first : scope.failure();
            Throwable seen = first;
            if (executionStarted) {
                executionStarted = false;
                try {
                    application.afterTestExecution(application.testContext(instance, name(), failure));
                } catch (Throwable e) {
                    seen = ScopedLifetimeSupport.recordFailure(seen, e);
                }
            }
            if (eachStarted) {
                eachStarted = false;
                try {
                    application.endTest();
                } catch (Throwable e) {
                    seen = ScopedLifetimeSupport.recordFailure(seen, e);
                }
            }
            if (methodStarted) {
                methodStarted = false;
                try {
                    application.afterTestMethod(application.testContext(instance, name(), failure));
                } catch (Throwable e) {
                    seen = ScopedLifetimeSupport.recordFailure(seen, e);
                }
            }
            return seen;
        }
    }

    /** Holds the stand-in test method. */
    private static final class StandIn {
        /** The test method the listeners see: none of its own annotations, so the test class's apply. */
        static final AnnotatedElement TEST_METHOD;

        static {
            try {
                TEST_METHOD = StandIn.class.getDeclaredMethod("scope");
            } catch (NoSuchMethodException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private StandIn() {}

        @SuppressWarnings("unused") // read reflectively, as the test method
        static void scope() {}
    }
}
