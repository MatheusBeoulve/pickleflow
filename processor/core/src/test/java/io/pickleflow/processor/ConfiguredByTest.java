package io.pickleflow.processor;

import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ConfiguredByTest {

    @TempDir
    Path directory;

    @AfterEach
    void forgetCalls() {
        Calls.take();
    }

    @Test
    void aTagConfigurerAddsAConfinedConfigurationAndObjects() {
        Compilation compilation = new Compilation(directory)
                .source("domain.Scoped", """
                        package domain;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                        @ConfiguredBy(ScopedConfigurer.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target({ElementType.TYPE, ElementType.METHOD})
                        public @interface Scoped {
                            String value();
                        }
                        """)
                .source("domain.Marker", """
                        package domain;
                        public record Marker(String value) {}
                        """)
                .source("domain.ScopedConfigurer", """
                        package domain;

                        import io.pickleflow.config.api.Configuration;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;

                        import java.util.List;
                        import java.util.Optional;

                        public final class ScopedConfigurer implements Configurer {
                            private final Scoped tag;

                            public ScopedConfigurer(Scoped tag) {
                                this.tag = tag;
                            }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                String value = tag.value();
                                scope.lifetime().addInstance(Configuration.class, new Configuration() {
                                    @Override
                                    public <T> Optional<T> get(String key, Class<T> clazz) {
                                        return "env".equals(key) ? Optional.of(clazz.cast(value)) : Optional.empty();
                                    }

                                    @Override
                                    public <T> List<T> getList(String key, Class<T> elementType) {
                                        return List.of();
                                    }
                                });
                                scope.lifetime().addInstance(Marker.class, new Marker(value));
                            }
                        }
                        """)
                .source("domain.CheckAround", """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Around;
                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.processor.Calls;

                        class CheckAround {
                            @Around(scope = "scenario")
                            @Where("@Scoped")
                            void check(Execution execution) throws Throwable {
                                Calls.add("marker " + execution.lifetime().getInstance(Marker.class).value());
                                execution.proceed();
                            }
                        }
                        """)
                .source("domain.OrderSteps", """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class OrderSteps {
                            @Given("the shop on {word}")
                            void shop(String environment) {
                                Calls.add("shop " + environment);
                            }
                        }
                        """)
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Orders
                          @Scoped("scoped")
                          Scenario: Scoped
                            Given the shop on ${env}
                          Scenario: Plain
                            Given the shop on ${env}
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of("env", "base"), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("marker scoped", "shop scoped", "shop base");
    }

    @Test
    void aWhereBoundConfigurerAppliesOnlyToMatchingScenarios() {
        Compilation compilation = new Compilation(directory)
                .source("domain.WhereConfigurer", """
                        package domain;

                        import io.pickleflow.config.api.Configuration;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;

                        import java.util.List;
                        import java.util.Optional;

                        public final class WhereConfigurer implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                scope.lifetime().addInstance(Configuration.class, new Configuration() {
                                    @Override
                                    public <T> Optional<T> get(String key, Class<T> clazz) {
                                        return "env".equals(key)
                                                ? Optional.of(clazz.cast("where")) : Optional.empty();
                                    }

                                    @Override
                                    public <T> List<T> getList(String key, Class<T> elementType) {
                                        return List.of();
                                    }
                                });
                            }
                        }
                        """)
                .source("domain.WhereHolder", """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.processor.api.ConfiguredBy;

                        @Where("@plain")
                        @ConfiguredBy(WhereConfigurer.class)
                        class WhereHolder {
                        }
                        """)
                .source("domain.OrderSteps", """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class OrderSteps {
                            @Given("the shop on {word}")
                            void shop(String environment) {
                                Calls.add("shop " + environment);
                            }
                        }
                        """)
                .feature("features/where.feature", """
                        Feature: Where
                          @plain
                          Scenario: Match
                            Given the shop on ${env}
                          Scenario: Miss
                            Given the shop on ${env}
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of("env", "base"), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("shop where", "shop base");
    }

    @Test
    void aTagConfigurerCanSupplyAScopedExpressionEngine() {
        Compilation compilation = new Compilation(directory)
                .source("engine.WithEngine", """
                        package engine;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Meta(targets = MetaTarget.SCENARIO)
                        @ConfiguredBy(EngineConfigurer.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface WithEngine {
                        }
                        """)
                .source("engine.EngineConfigurer", """
                        package engine;

                        import io.pickleflow.expression.api.ExpressionContext;
                        import io.pickleflow.expression.api.ExpressionEngine;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;

                        import java.util.Optional;

                        public final class EngineConfigurer implements Configurer {
                            public EngineConfigurer(WithEngine tag) {
                            }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                scope.lifetime().addInstance(ExpressionEngine.class, new ExpressionEngine() {
                                    @Override
                                    public <T> Optional<T> evaluate(String expression, ExpressionContext context,
                                                                    Class<T> clazz) {
                                        return Optional.of(clazz.cast("engine:" + expression));
                                    }
                                });
                            }
                        }
                        """)
                .source("engine.EngineSteps", """
                        package engine;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class EngineSteps {
                            @Given("the expression is {word}")
                            void expression(String value) {
                                Calls.add("expression " + value);
                            }
                        }
                        """)
                .feature("features/engine.feature", """
                        # extended: true
                        Feature: Engines
                          @WithEngine
                          Scenario: Scoped engine
                            Given the expression is #{ignored}
                          Scenario: Plain
                            Given the expression is plain
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("expression engine:ignored", "expression plain");
    }

    @Test
    void tagAndWhereConfigurersShareOneOrder() {
        Compilation compilation = new Compilation(directory)
                .source("order.Ordered", """
                        package order;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Meta(targets = MetaTarget.SCENARIO)
                        @ConfiguredBy(value = Late.class, order = 5)
                        @ConfiguredBy(value = Early.class, order = 1)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.METHOD)
                        public @interface Ordered {
                        }
                        """)
                .source("order.Early", """
                        package order;

                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.processor.Calls;

                        public final class Early implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("early");
                            }
                        }
                        """)
                .source("order.Late", """
                        package order;

                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.processor.Calls;

                        public final class Late implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("late");
                            }
                        }
                        """)
                .source("order.WhereMiddle", """
                        package order;

                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.processor.Calls;
                        import io.pickleflow.processor.api.ConfiguredBy;

                        @Where("@Ordered")
                        @ConfiguredBy(value = WhereMiddle.class, order = 3)
                        public final class WhereMiddle implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("where");
                            }
                        }
                        """)
                .source("order.Steps", """
                        package order;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class Steps {
                            @Given("a step")
                            void step() {
                                Calls.add("step");
                            }
                        }
                        """)
                .feature("features/order.feature", """
                        Feature: Order
                          @Ordered
                          Scenario: Ordered
                            Given a step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("early", "where", "late", "step");
    }

    @Test
    void aFeatureTagConfigurerAppliesToItsScenarios() {
        Compilation compilation = new Compilation(directory)
                .source("domain.Scoped", """
                        package domain;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                        @ConfiguredBy(ScopedConfigurer.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target({ElementType.TYPE, ElementType.METHOD})
                        public @interface Scoped {
                            String value();
                        }
                        """)
                .source("domain.ScopedConfigurer", """
                        package domain;

                        import io.pickleflow.config.api.Configuration;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.platform.api.Configurer;

                        import java.util.List;
                        import java.util.Optional;

                        public final class ScopedConfigurer implements Configurer {
                            public ScopedConfigurer(Scoped tag) {
                            }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                scope.lifetime().addInstance(Configuration.class, new Configuration() {
                                    @Override
                                    public <T> Optional<T> get(String key, Class<T> clazz) {
                                        return "env".equals(key)
                                                ? Optional.of(clazz.cast("feature-scope")) : Optional.empty();
                                    }

                                    @Override
                                    public <T> List<T> getList(String key, Class<T> elementType) {
                                        return List.of();
                                    }
                                });
                            }
                        }
                        """)
                .source("domain.OrderSteps", """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class OrderSteps {
                            @Given("the shop on {word}")
                            void shop(String environment) {
                                Calls.add("shop " + environment);
                            }
                        }
                        """)
                .feature("features/feature-scope.feature", """
                        # extended: true
                        @Scoped("feature-scope")
                        Feature: Feature scope
                          Scenario: One
                            Given the shop on ${env}
                          Scenario: Two
                            Given the shop on ${env}
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of("env", "base"), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("shop feature-scope", "shop feature-scope");
    }

    private static final String SHOP_TAG = """
                        package domain;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.gherkin.model.tag.MetaTarget;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                        @ConfiguredBy(ShopConfigurer.class)
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target({ElementType.TYPE, ElementType.METHOD})
                        public @interface Shop {
                            String value();
                        }
                        """;

    private static final String SHOP_CONFIGURER = """
                        package domain;

                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.processor.Calls;

                        public final class ShopConfigurer implements Configurer {
                            private final Shop tag;

                            public ShopConfigurer(Shop tag) {
                                this.tag = tag;
                            }

                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("open " + tag.value());
                                scope.lifetime().addInstance(ShopName.class, new ShopName(tag.value()));
                                scope.lifetime().onClose(() -> Calls.add("close " + tag.value()));
                            }
                        }
                        """;

    private static final String STEPS = """
                        package domain;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class Steps {
                            @Given("a step")
                            void step() {
                                Calls.add("step");
                            }
                        }
                        """;

    private static final String SHOP_NAME = """
                        package domain;
                        public record ShopName(String value) {}
                        """;

    @Test
    void whatAConfigurerHandsToTheLifetimeIsClosedWhenTheScopeEnds() {
        Compilation compilation = new Compilation(directory)
                .source("domain.Shop", SHOP_TAG)
                .source("domain.ShopConfigurer", SHOP_CONFIGURER)
                .source("domain.ShopName", SHOP_NAME)
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Orders
                          @Shop("one")
                          Scenario: One
                            Given a step
                          @Shop("two")
                          Scenario: Two
                            Given a step
                        """)
                .source("domain.Steps", STEPS)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("open one", "step", "close one", "open two", "step", "close two");
    }

    @Test
    void aPlaceholderInTheTagIsResolvedBeforeTheConfigurerIsMade() {
        Compilation compilation = new Compilation(directory)
                .source("domain.Shop", SHOP_TAG)
                .source("domain.ShopConfigurer", SHOP_CONFIGURER)
                .source("domain.ShopName", SHOP_NAME)
                .source("domain.Steps", STEPS)
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Orders
                          @Shop("${shop.name}")
                          Scenario: Configured
                            Given a step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of("shop.name", "resolved"), new ArrayList<>());

        assertThat(result.status()).as("%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("open resolved", "step", "close resolved");
    }

    @Test
    void aLibrarysConfigurerTagIsImplementedInTheLibraryAndConfiguresTheAppsScenarios() {
        Compilation library = new Compilation(directory.resolve("library"))
                .option("-Apickleflow.project=library")
                .source("domain.Shop", SHOP_TAG)
                .source("domain.ShopConfigurer", SHOP_CONFIGURER)
                .source("domain.ShopName", SHOP_NAME)
                .compile();
        Compilation app = new Compilation(directory.resolve("app"))
                .option("-Apickleflow.project=app")
                .dependsOn(library)
                .source("app.AppSteps", """
                        package app;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class AppSteps {
                            @Given("a step")
                            void step() {
                                Calls.add("step");
                            }
                        }
                        """)
                .feature("app/order.feature", """
                        # extended: true
                        Feature: Orders
                          @Shop("library")
                          Scenario: Configured
                            Given a step
                        """)
                .compile();

        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(app.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(library.generated()).contains("domain.Shop__Tag");
        assertThat(app.generated()).doesNotContain("domain.Shop__Tag");
        Result result = app.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).as("%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("open library", "step", "close library");
    }

    @Test
    void aLibrarysWhereBoundConfigurerReachesTheAppsScenarios() {
        Compilation library = new Compilation(directory.resolve("library"))
                .option("-Apickleflow.project=library")
                .source("support.Marked", """
                        package support;

                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.processor.api.ConfiguredBy;

                        @Where("@marked")
                        @ConfiguredBy(MarkedConfigurer.class)
                        class Marked {}
                        """)
                .source("support.MarkedConfigurer", """
                        package support;

                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.processor.Calls;

                        public final class MarkedConfigurer implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("configured " + scope.node().descriptor().name());
                            }
                        }
                        """)
                .compile();
        Compilation app = new Compilation(directory.resolve("app"))
                .option("-Apickleflow.project=app")
                .dependsOn(library)
                .source("app.AppSteps", """
                        package app;

                        import io.pickleflow.glue.annotation.api.Given;
                        import io.pickleflow.processor.Calls;

                        class AppSteps {
                            @Given("a step")
                            void step() {
                                Calls.add("step");
                            }
                        }
                        """)
                .feature("app/order.feature", """
                        # extended: true
                        Feature: Orders
                          @marked
                          Scenario: Marked
                            Given a step
                          Scenario: Plain
                            Given a step
                        """)
                .compile();

        assertThat(library.messages(Diagnostic.Kind.ERROR)).isEmpty();
        assertThat(app.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = app.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("configured Marked", "step", "step");
    }

    @Test
    void theFiltersOfThePackageATagIsDeclaredInDoNotNarrowItsConfigurers() {
        Compilation compilation = new Compilation(directory)
                .source("domain.package-info", """
                        @Where("@never")
                        package domain;

                        import io.pickleflow.glue.annotation.api.Where;
                        """)
                .source("domain.Shop", SHOP_TAG)
                .source("domain.ShopConfigurer", SHOP_CONFIGURER)
                .source("domain.ShopName", SHOP_NAME)
                .source("shop.Steps", STEPS.replace("package domain;", "package shop;"))
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Orders
                          @Shop("everywhere")
                          Scenario: Configured
                            Given a step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).as("%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("open everywhere", "step", "close everywhere");
    }

    @Test
    void aComposedAnnotationBindsItsConfigurerWhereItIsUsedNotWhereItIsDeclared() {
        Compilation compilation = new Compilation(directory)
                .source("support.Payments", """
                        package support;

                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Where("@payments")
                        @ConfiguredBy(PaymentsConfigurer.class)
                        @Retention(RetentionPolicy.CLASS)
                        @Target(ElementType.TYPE)
                        public @interface Payments {}
                        """)
                .source("support.Unused", """
                        package support;

                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.processor.api.ConfiguredBy;
                        import java.lang.annotation.*;

                        @Where("@payments")
                        @ConfiguredBy(UnusedConfigurer.class)
                        @Retention(RetentionPolicy.CLASS)
                        @Target(ElementType.TYPE)
                        public @interface Unused {}
                        """)
                .source("support.PaymentsConfigurer", """
                        package support;

                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.processor.Calls;

                        public final class PaymentsConfigurer implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("payments " + scope.node().descriptor().name());
                            }
                        }
                        """)
                .source("support.UnusedConfigurer", """
                        package support;

                        import io.pickleflow.platform.api.Configurer;
                        import io.pickleflow.platform.api.ConfigurationScope;
                        import io.pickleflow.processor.Calls;

                        public final class UnusedConfigurer implements Configurer {
                            @Override
                            public void configure(ConfigurationScope scope) {
                                Calls.add("unused");
                            }
                        }
                        """)
                .source("support.PaymentsBinding", """
                        package support;

                        @Payments
                        final class PaymentsBinding {}
                        """)
                .source("domain.Steps", STEPS)
                .feature("features/order.feature", """
                        # extended: true
                        Feature: Orders
                          @payments
                          Scenario: Paid
                            Given a step
                          Scenario: Free
                            Given a step
                        """)
                .compile();

        assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
        Result result = compilation.run(Map.of(), new ArrayList<>());

        assertThat(result.status()).as("%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(Calls.take()).containsExactly("payments Paid", "step", "step");
    }
}
