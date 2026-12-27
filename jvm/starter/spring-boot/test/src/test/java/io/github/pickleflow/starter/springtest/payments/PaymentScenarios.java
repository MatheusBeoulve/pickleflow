package io.github.pickleflow.starter.springtest.payments;

import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.springboot.test.SpringScenarios;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What the {@code @payments} scenarios run as tests of: a class giving their context alone, with no steps. */
@SpringScenarios
@Where("@payments")
@SpringBootTest(classes = PaymentScenarios.PaymentApp.class)
public class PaymentScenarios {

    /** The ledger of the scenario's context, filled as the test instance is prepared. */
    @Autowired
    @Nullable Ledger ledger;

    /** The payments application. */
    @Configuration(proxyBeanMethods = false)
    public static class PaymentApp {
        @Bean
        Ledger ledger() {
            return new Ledger();
        }
    }

    /** What payments are booked in. */
    public static final class Ledger {
        private int total;

        void book(int amount) {
            total += amount;
        }

        int total() {
            return total;
        }
    }
}
