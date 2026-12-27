package io.github.pickleflow.interchange.events;

/**
 * When an around runs relative to what it wraps, so reports can show hooks as {@code before} or {@code after}.
 *
 * @since 0.1.0
 */
public enum AroundPhase {
    /** Wraps what it surrounds, running code both before and after proceeding. */
    AROUND,
    /** Runs before what it wraps, such as Cucumber's {@code @Before} or {@code @BeforeStep}. */
    BEFORE,
    /** Runs after what it wraps, such as Cucumber's {@code @After} or {@code @AfterStep}. */
    AFTER
}
