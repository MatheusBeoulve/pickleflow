package io.github.pickleflow.starter.springtest;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.indexer.api.ConfiguredBy;
import io.github.pickleflow.injection.spring.ScenarioScoped;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.core.PickleFlowRuntime;
import io.github.pickleflow.runner.core.RunnerConfigurations;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test proving a real {@code @Meta} + {@code @ConfiguredBy} tag indexes with {@code PickleFlowIndexer}
 * and executes through {@link PickleFlowRuntime} using {@link SpringTestConfigurer}.
 */
@NullMarked
public class SpringTestConfiguredByIT {

    @AfterEach
    void cleanup() {
        SpringTestConfigurer.clearCache();
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    public static class ShopConfig {
        public ShopConfig() {}

        @Bean
        GreetingService greetingService(@Value("${shop.greeting:hello}") String greeting) {
            return new GreetingService(greeting);
        }

        @Bean
        @ScenarioScoped
        ScenarioBag scenarioBag() {
            return new ScenarioBag();
        }
    }

    public record GreetingService(String greeting) {}

    public static final class ScenarioBag {
        private static final AtomicInteger SEQ = new AtomicInteger();
        static final Set<Integer> SEEN = ConcurrentHashMap.newKeySet();
        final int id = SEQ.incrementAndGet();
    }

    @SpringBootTest(classes = ShopConfig.class, properties = "shop.greeting=bom-dia")
    public static class ShopSpringSpec {
        public ShopSpringSpec() {}
    }

    public static final class ShopSpringConfigurer implements Configurer {
        public ShopSpringConfigurer() {}

        @Override
        public void configure(ConfigurationScope scope) {
            SpringTestConfigurer.of(ShopSpringSpec.class).configure(scope);
        }
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @ConfiguredBy(ShopSpringConfigurer.class)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface WithShopSpring {}

    public static final class ShopSpringSteps {
        private final GreetingService greetingService;
        private final ScenarioBag bag;
        private final Configuration configuration;

        public ShopSpringSteps(GreetingService greetingService, ScenarioBag bag, Configuration configuration) {
            this.greetingService = greetingService;
            this.bag = bag;
            this.configuration = configuration;
        }

        @Given("a Spring test context configured via meta tag")
        public void checkContext() {
            assertThat(greetingService.greeting()).isEqualTo("bom-dia");
            assertThat(configuration.get("shop.greeting", String.class)).contains("bom-dia");
            assertThat(configuration.get("app.runner", String.class)).contains("from-runner");
        }

        @Then("each scenario receives a fresh Spring scenario bag")
        public void checkFreshBag() {
            assertThat(ScenarioBag.SEEN.add(bag.id)).isTrue();
        }
    }

    @Test
    void runsFeatureWithMetaConfiguredBySpringTestConfigurer() {
        ScenarioBag.SEEN.clear();
        Result result = PickleFlowRuntime.builder(SpringTestConfiguredByIT.class.getClassLoader())
                .configuration(RunnerConfigurations.ofMap(Map.of("app.runner", "from-runner")))
                .build()
                .run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(ScenarioBag.SEEN).hasSize(2);
    }
}
