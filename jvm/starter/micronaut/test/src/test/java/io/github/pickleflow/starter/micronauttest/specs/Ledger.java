package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Requires;
import io.micronaut.data.connection.ConnectionOperations;
import jakarta.inject.Singleton;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Writes through the connection of the transaction the test runs in. */
@Singleton
@Requires(property = "fixture.db")
public class Ledger {
    private final ConnectionOperations<Connection> connections;

    public Ledger(ConnectionOperations<Connection> connections) {
        this.connections = connections;
    }

    public void add(String item) throws SQLException {
        try (PreparedStatement insert = connections.getConnectionStatus().getConnection()
                .prepareStatement("INSERT INTO entry (item) VALUES (?)")) {
            insert.setString(1, item);
            insert.executeUpdate();
        }
    }

    public int count() throws SQLException {
        try (PreparedStatement select = connections.getConnectionStatus().getConnection()
                .prepareStatement("SELECT COUNT(*) FROM entry");
             ResultSet rows = select.executeQuery()) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
