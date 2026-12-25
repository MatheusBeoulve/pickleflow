package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Tells the run's listeners of something while a node runs, as a {@link Published} event: a middleware through its
 * {@link Execution}, glue through the publisher of its lifetime.
 *
 * <p>The engine adds a publisher to every lifetime it opens, and to a lifetime a configurer replaces it with
 * ({@link io.github.pickleflow.injection.api.Lifetime#addInstance}), so glue has it injected as it has any object of
 * its lifetime, or gets it from the lifetime. That publisher tells of the step running in its lifetime on the calling
 * thread, and else of the node that opened the lifetime, such as the scenario.</p>
 *
 * <pre>{@code
 * public CheckoutSteps(Publisher publisher, Browser browser) { ... }
 *
 * @Then("the order is confirmed")
 * public void confirmed() {
 *     publisher.publish(Published.ATTACHMENT, Map.of("name", new Value.Text("confirmation")),
 *             new Content("image/png", new Content.Binary(browser.screenshot())));
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
public interface Publisher {

    /**
     * Publishes a {@link Published} event of the node it tells of, belonging to the attempt running then. Any thread
     * may call it while that attempt runs.
     *
     * @param type    what it is, such as {@value Published#ATTACHMENT}
     * @param data    its data, by name
     * @param content what it carries as a whole, or {@code null}
     * @throws NullPointerException     if {@code type}, {@code data}, a name or a value is {@code null}
     * @throws IllegalArgumentException if {@code type} or a name is blank
     * @throws IllegalStateException    once that attempt is over
     */
    void publish(String type, Map<String, Value> data, @Nullable Content content);
}
