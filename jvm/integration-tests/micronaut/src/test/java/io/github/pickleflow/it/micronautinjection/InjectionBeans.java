package io.github.pickleflow.it.micronautinjection;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.h2.jdbcx.JdbcDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** The application's greeters and its database, named by {@code injection.db}. */
@Factory
@Requires(property = "injection.db")
public class InjectionBeans {

    @Singleton
    @Named("formal")
    Greeter formalGreeter() {
        return new Greeter("Good day");
    }

    @Singleton
    @Named("casual")
    Greeter casualGreeter() {
        return new Greeter("Hi");
    }

    @Singleton
    @Named("default")
    DataSource dataSource(@Value("${injection.db}") String name) throws SQLException {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS orders (item VARCHAR(64))");
        }
        return dataSource;
    }
}
