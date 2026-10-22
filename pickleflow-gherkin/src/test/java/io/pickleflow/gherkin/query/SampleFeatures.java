package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.Meta;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Two features shared by the query tests.
 *
 * <pre>
 * # extended: true
 * &#64;commerce &#64;Priority(2)
 * Feature: Checkout Processing                       (classpath:/features/checkout/payment.feature)
 *   Background:
 *     Given catalog ready
 *
 *   &#64;smoke &#64;Retry(maxAttempts = 3, reason = "gateway")
 *   Scenario: Complete card payment
 *     Given cart has items
 *     When user pays with card
 *
 *   &#64;Environments(["staging", "prod"])
 *   Rule: Discount Tiers
 *     &#64;slow &#64;Priority(1)
 *     Scenario Outline: Volume pricing
 *       Given &lt;count&gt; items in cart
 *       &#64;bulk
 *       Examples:
 *         | count |
 *         | 10    |
 *
 * &#64;security
 * Feature: Security Audit
 *   &#64;smoke
 *   Scenario: Token validation
 *     When bearer token is verified
 * </pre>
 */
public final class SampleFeatures {

    @Meta("Priority")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Priority {
        int value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Retry {
        int maxAttempts() default 1;
        String reason() default "";
    }

    public static final Scenario CARD_PAYMENT = Scenario.builder()
            .name("Complete card payment")
            .addTag(Tag.of("smoke"))
            .addTag(Tag.of("Retry", Map.of("maxAttempts", 3, "reason", "gateway")))
            .addStep(StepNode.given("cart has items"))
            .addStep(StepNode.when("user pays with card"))
            .line(8)
            .build();

    public static final Scenario VOLUME_PRICING = Scenario.builder()
            .name("Volume pricing")
            .addTag(Tag.of("slow"))
            .addTag(Tag.of("Priority", 1))
            .addStep(StepNode.given("<count> items in cart"))
            .addExamples(Examples.builder().addTag(Tag.of("bulk")).headers("count").addRow("10").line(18).build())
            .line(15)
            .build();

    public static final Rule DISCOUNT_TIERS = Rule.builder()
            .name("Discount Tiers")
            .addTag(Tag.of("Environments", List.of("staging", "prod")))
            .addScenario(VOLUME_PRICING)
            .line(13)
            .build();

    public static final Feature CHECKOUT = Feature.builder()
            .extended(true)
            .name("Checkout Processing")
            .addTag(Tag.of("commerce"))
            .addTag(Tag.of("Priority", 2))
            .background(Background.builder().addStep(StepNode.given("catalog ready")).line(4).build())
            .addScenario(CARD_PAYMENT)
            .addRule(DISCOUNT_TIERS)
            .sourceUri(URI.create("classpath:/features/checkout/payment.feature"))
            .line(3)
            .build();

    public static final Scenario TOKEN_VALIDATION = Scenario.builder()
            .name("Token validation")
            .addTag(Tag.of("smoke"))
            .addStep(StepNode.when("bearer token is verified"))
            .line(3)
            .build();

    public static final Feature AUDIT = Feature.builder()
            .name("Security Audit")
            .addTag(Tag.of("security"))
            .addScenario(TOKEN_VALIDATION)
            .line(2)
            .build();

    public static final List<Feature> FEATURES = List.of(CHECKOUT, AUDIT);

    private SampleFeatures() {}
}
