package io.github.pickleflow.it.springinjection;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stores orders, and tells the application of each. */
public class Orders {

    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    public Orders(JdbcTemplate jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /**
     * @param item what is ordered
     */
    public void place(String item) {
        jdbc.update("insert into orders (item) values (?)", item);
        events.publishEvent(new OrderPlaced(item));
    }

    /**
     * @return how many orders are stored
     */
    public int count() {
        Integer count = jdbc.queryForObject("select count(*) from orders", Integer.class);
        return count == null ? 0 : count;
    }
}
