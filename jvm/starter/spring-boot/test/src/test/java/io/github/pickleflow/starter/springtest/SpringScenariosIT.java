package io.github.pickleflow.starter.springtest;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.starter.springboot.test.SpringScenarios;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * End-to-end test of {@link SpringScenarios}: indexed with the module and run through {@link PickleFlowRuntime}, the
 * {@code @orders} scenarios run as Spring tests of {@link OrderSteps}, whose bean override reaches the other glue of
 * the scenario and starts over in each.
 */
@NullMarked
public class SpringScenariosIT {

    static final List<Object> MOCKS = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanup() {
        SpringTestConfigurer.clearCache();
    }

    /** What orders check. */
    public interface Stock {
        int available(String item);
    }

    /** The application's order service. */
    public static final class Orders {
        private final Stock stock;

        Orders(Stock stock) {
            this.stock = stock;
        }

        String place(String item) {
            return stock.available(item) > 0 ? "accepted" : "rejected";
        }
    }

    /** The application, which has no stock of its own: each scenario's comes from {@link OrderSteps}. */
    @Configuration(proxyBeanMethods = false)
    public static class ShopApp {
        public ShopApp() {}

        @Bean
        Orders orders(Stock stock) {
            return new Orders(stock);
        }
    }

    /** What the {@code @orders} scenarios run as tests of, with a mock stock. */
    @SpringScenarios
    @Where("@orders")
    @SpringBootTest(classes = ShopApp.class)
    public static final class OrderSteps {
        @MockitoBean
        @Nullable Stock stock;
        @Autowired
        @Nullable Orders orders;
        private @Nullable String outcome;

        public OrderSteps() {}

        @Given("{string} is in stock")
        public void inStock(String item) {
            when(Objects.requireNonNull(stock).available(item)).thenReturn(1);
        }

        @When("the customer orders {string}")
        public void order(String item) {
            outcome = Objects.requireNonNull(orders).place(item);
        }

        @Then("the order is {string}")
        public void outcome(String expected) {
            assertThat(outcome).isEqualTo(expected);
        }
    }

    /** Other glue of the scenario, made from the same context. */
    public static final class StockSteps {
        private final Stock stock;

        public StockSteps(Stock stock) {
            this.stock = stock;
        }

        @Then("the stock was checked for {string}")
        public void checked(String item) {
            verify(stock).available(item);
            MOCKS.add(stock);
        }
    }

    @Test
    void scenariosRunAsSpringTestsOfTheSpringScenariosClassSharingItsMockWithOtherGlue() {
        MOCKS.clear();
        Result result = PickleFlowRuntime.builder(SpringScenariosIT.class.getClassLoader()).build().run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(MOCKS).hasSize(2);
    }
}
