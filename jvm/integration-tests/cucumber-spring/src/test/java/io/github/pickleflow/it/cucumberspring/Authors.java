package io.github.pickleflow.it.cucumberspring;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** The authors, by id. */
public class Authors {
    private final AtomicLong ids = new AtomicLong();
    private final Map<Long, Author> byId = new ConcurrentHashMap<>();

    public Author register(String name) {
        Author author = new Author(ids.incrementAndGet(), name);
        byId.put(author.id(), author);
        return author;
    }

    public record Author(long id, String name) {}
}
