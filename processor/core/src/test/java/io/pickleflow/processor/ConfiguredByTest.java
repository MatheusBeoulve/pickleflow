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

}
