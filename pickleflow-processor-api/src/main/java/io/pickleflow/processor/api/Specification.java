package io.pickleflow.processor.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.Node;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * Public entry point for assembling executable PickleFlow specifications inside
 * {@code @ExecutableSpecification} factory methods without depending on runtime
 * implementation modules at compile time.
 */
public final class Specification {

    private Specification() {}

    /**
     * Creates a new specification builder with the default name {@code "PickleFlow"}.
     *
     * @return fluent builder backed by {@link SpecificationProvider}
     */
    public static Builder builder() {
        return builder("PickleFlow");
    }

    /**
     * Creates a new specification builder with the supplied suite name.
     *
     * @param name display name of the root suite
     * @return fluent builder backed by {@link SpecificationProvider}
     */
    public static Builder builder(String name) {
        Objects.requireNonNull(name, "name");
        @Nullable ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            for (SpecificationProvider provider : ServiceLoader.load(SpecificationProvider.class, tccl)) {
                return provider.builder(name);
            }
        }
        @Nullable ClassLoader own = Specification.class.getClassLoader();
        if (own != null && own != tccl) {
            for (SpecificationProvider provider : ServiceLoader.load(SpecificationProvider.class, own)) {
                return provider.builder(name);
            }
        }
        for (SpecificationProvider provider : ServiceLoader.load(SpecificationProvider.class)) {
            return provider.builder(name);
        }
        throw new IllegalStateException(
                "No SpecificationProvider found via ServiceLoader; ensure pickleflow-platform is on the runtime classpath/module path");
    }

    /**
     * Fluent builder yielding a composed {@link Suite} or {@link Stream} of {@link Node}s.
     */
    public interface Builder {

        /**
         * Overrides the root suite display name.
         *
         * @param name suite display name
         * @return this builder
         */
        Builder name(String name);

        /**
         * Appends Extended Gherkin feature resource URIs (for example {@code classpath:features/checkout.feature}).
         *
         * @param uris feature locations
         * @return this builder
         */
        Builder features(String... uris);

        /**
         * Appends properties configuration resource URIs (for example {@code classpath:checkout-test.properties}).
         *
         * @param uris configuration locations
         * @return this builder
         */
        Builder config(String... uris);

        /**
         * Supplies an explicit {@link Configuration} instance instead of loading properties files.
         *
         * @param configuration configuration instance
         * @return this builder
         */
        Builder config(Configuration configuration);

        /**
         * Filters loaded features and scenarios using a PickleFlow Query Language expression.
         *
         * @param query query expression (for example {@code "@smoke AND NOT @wip"})
         * @return this builder
         */
        Builder where(String query);

        /**
         * Executes features in serial order (default).
         *
         * @return this builder
         */
        Builder serial();

        /**
         * Executes features and scenarios concurrently.
         *
         * @return this builder
         */
        Builder parallel();

        /**
         * Executes features using a worker pool capped at {@code maxConcurrency}.
         *
         * @param maxConcurrency positive worker concurrency cap
         * @return this builder
         */
        Builder pool(int maxConcurrency);

        /**
         * Attaches a suite-level middleware.
         *
         * @param order      middleware sort order (lower executes outermost)
         * @param middleware middleware callback
         * @return this builder
         */
        Builder around(int order, Middleware middleware);

        /**
         * Attaches a suite-level worker middleware.
         *
         * @param order      middleware sort order
         * @param middleware middleware callback
         * @return this builder
         */
        Builder aroundWorker(int order, Middleware middleware);

        /**
         * Attaches a suite-level child middleware around each top-level feature suite.
         *
         * @param order      middleware sort order
         * @param middleware middleware callback
         * @return this builder
         */
        Builder aroundEach(int order, Middleware middleware);

        /**
         * Overrides the root {@link ObjectFactory} used when executing this specification suite.
         *
         * @param objects custom object factory
         * @return this builder
         */
        Builder objects(ObjectFactory objects);

        /**
         * Overrides the {@link EventPublisher} receiving lifecycle and custom events for this suite.
         *
         * @param events custom event publisher
         * @return this builder
         */
        Builder events(EventPublisher events);

        /**
         * Sets the {@link ClassLoader} used for loading classpath resources and runtime providers.
         *
         * @param classLoader class loader
         * @return this builder
         */
        Builder classLoader(ClassLoader classLoader);

        /**
         * Resolves configuration, features, query filters, and suite providers into a runnable {@link Suite}.
         *
         * @return executable suite node
         */
        Suite buildSuite();

        /**
         * Builds the specification suite and returns it as a single-element {@link Stream} of {@link Node}s.
         *
         * @return stream containing the root suite node
         */
        Stream<Node> build();
    }
}
