package io.pickleflow.platform.api;

/**
 * Factory creating serial, parallel, or worker-pooled {@link Suite} handles without coupling callers to a concrete
 * runtime implementation.
 */
public interface SuiteFactory {

    /**
     * Creates a new chained {@link Suite} whose children execute sequentially in declaration order.
     *
     * @param name suite display name
     * @return fresh serial suite ready for {@link Suite#add(TestNode)} or {@link Suite#add(String, Invocation)} chaining
     */
    Suite serial(String name);

    /**
     * Creates a new chained {@link Suite} whose direct children may execute concurrently.
     *
     * @param name suite display name
     * @return fresh parallel suite ready for {@link Suite#add(TestNode)} or {@link Suite#add(String, Invocation)} chaining
     */
    Suite parallel(String name);

    /**
     * Creates a new chained {@link Suite} executed by up to {@code maxConcurrency} concurrent workers pulling children
     * from a shared queue. Each worker lane wraps its pulled children with {@link Suite#aroundWorker(int, Middleware)}
     * and its own child {@link io.pickleflow.injection.api.ObjectFactory} scope.
     *
     * @param name           suite display name
     * @param maxConcurrency maximum concurrent worker lanes (must be positive)
     * @return fresh pooled suite ready for {@link Suite#add(TestNode)} or {@link Suite#add(String, Invocation)} chaining
     */
    Suite pool(String name, int maxConcurrency);
}
