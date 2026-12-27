package io.github.pickleflow.it.springinjection;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

/** The application the injection scenarios run against. */
@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
public class InjectionApp {

    @Bean
    DataSource dataSource() {
        return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true)
                .addScript("injection/schema.sql").build();
    }

    @Bean
    JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    DataSourceTransactionManager transactionManager(DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean
    PaymentGateway paymentGateway() {
        return item -> true;
    }

    @Bean
    Checkout checkout(PaymentGateway gateway) {
        return new Checkout(gateway);
    }

    @Bean
    Orders orders(JdbcTemplate jdbc, ApplicationEventPublisher events) {
        return new Orders(jdbc, events);
    }

    @Bean
    @Qualifier("formal")
    Greeter formalGreeter() {
        return new Greeter("Good day");
    }

    @Bean
    @Qualifier("casual")
    Greeter casualGreeter() {
        return new Greeter("Hi");
    }

    @Bean
    @Profile("audit")
    AuditTrail auditTrail() {
        return new AuditTrail();
    }
}
