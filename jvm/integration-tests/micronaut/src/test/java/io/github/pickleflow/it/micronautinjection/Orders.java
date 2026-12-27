package io.github.pickleflow.it.micronautinjection;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.data.connection.ConnectionOperations;
import jakarta.inject.Singleton;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Stores orders through the connection of the transaction the scenario runs in, and tells the application of each. */
@Singleton
@Requires(property = "injection.db")
public class Orders {

    private final ConnectionOperations<Connection> connections;
    private final ApplicationEventPublisher<OrderPlaced> events;

    public Orders(ConnectionOperations<Connection> connections, ApplicationEventPublisher<OrderPlaced> events) {
        this.connections = connections;
        this.events = events;
    }

    /**
     * @param item what is ordered
     */
    public void place(String item) throws SQLException {
        try (PreparedStatement insert = connections.getConnectionStatus().getConnection()
                .prepareStatement("INSERT INTO orders (item) VALUES (?)")) {
            insert.setString(1, item);
            insert.executeUpdate();
        }
        events.publishEvent(new OrderPlaced(item));
    }

    /**
     * @return how many orders are stored
     */
    public int count() throws SQLException {
        try (PreparedStatement select = connections.getConnectionStatus().getConnection()
                .prepareStatement("SELECT COUNT(*) FROM orders");
             ResultSet rows = select.executeQuery()) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
