package io.pickleflow.glue.annotation.api;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class GlueAnnotationApiTest {

    /** An event a listener observes. */
    record ScenarioFinished(String scenario) {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @Step(kind = StepType.Kind.GIVEN)
    @interface Given {
        String value();
    }

    @Where("@smoke AND NOT @wip")
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD})
    @interface FastSmoke {}

    @Around(scope = "scenario")
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface AroundScenario {}

    /** Glue written against glue-annotation-api only; it compiling is half of what this test checks. */
    static final class SampleSteps {

        @Step(value = "a cart worth {cents}", kind = StepType.Kind.GIVEN, description = "Seeds cart total")
        @Step(value = "the shopper starts with {cents}", kind = StepType.Kind.GIVEN)
        void seedCart(int cents) {
        }

        @Given("an empty cart")
        void emptyCart() {
        }

        @FastSmoke
        @Given("a smoke cart")
        void smokeCart() {
        }

        @Observer(order = 10)
        void onScenarioFinished(ScenarioFinished event) {
        }

        @ParameterType(value = "cents", regexps = {"\\d+"}, description = "Monetary amount in cents")
        int cents(String text) {
            return Integer.parseInt(text);
        }

        @DocStringType({"json", "application/json"})
        Map<String, String> json(String body) {
            return Map.of("body", body);
        }

        @Around(scope = "feature", order = -1)
        @Around(scope = "scenario")
        @Where("@db")
        void inTransaction(Runnable scenario) {
            scenario.run();
        }

        @Step("a customer")
        void customer(@Transpose Map<String, String> customer) {
        }

        @DefaultConverter
        Object convert(Object from, Type to) {
            return from;
        }

        @DataTableType
        List<Map<String, String>> rows(DataTable table) {
            return table.asMaps();
        }
    }

    @Glue(_visibility = Glue.Visibility.LIBRARY)
    static final class LibrarySteps {

        @Step("a library step")
        void libraryStep() {
        }
    }

    @Test
    void glueAnnotationsAreReadableAtRuntime() throws NoSuchMethodException {
        Method seedCart = SampleSteps.class.getDeclaredMethod("seedCart", int.class);
        assertThat(seedCart.getAnnotationsByType(Step.class))
                .extracting(Step::value, Step::kind, Step::description)
                .containsExactly(
                        tuple("a cart worth {cents}", StepType.Kind.GIVEN, "Seeds cart total"),
                        tuple("the shopper starts with {cents}", StepType.Kind.GIVEN, ""));

        Method emptyCart = SampleSteps.class.getDeclaredMethod("emptyCart");
        assertThat(emptyCart.getAnnotation(Given.class).annotationType().getAnnotation(Step.class).kind())
                .isEqualTo(StepType.Kind.GIVEN);
        assertThat(FastSmoke.class.getAnnotation(Where.class).value()).isEqualTo("@smoke AND NOT @wip");

        ParameterType cents = SampleSteps.class.getDeclaredMethod("cents", String.class)
                .getAnnotation(ParameterType.class);
        assertThat(cents.value()).isEqualTo("cents");
        assertThat(cents.regexps()).containsExactly("\\d+");
        assertThat(cents.placeholder()).as("{name} unless given").isEmpty();
        assertThat(cents.valueGroup()).as("the whole match unless given").isZero();
        assertThat(cents.escape()).as("no escapes unless given").isEmpty();
        assertThat(SampleSteps.class.getDeclaredMethod("onScenarioFinished", ScenarioFinished.class)
                .getAnnotation(Observer.class).order()).isEqualTo(10);
        assertThat(SampleSteps.class.getDeclaredMethod("json", String.class).getAnnotation(DocStringType.class)
                .value()).containsExactly("json", "application/json");
        assertThat(SampleSteps.class.getDeclaredMethod("rows", DataTable.class)
                .isAnnotationPresent(DataTableType.class)).isTrue();
        assertThat(LibrarySteps.class.getAnnotation(Glue.class)._visibility()).isEqualTo(Glue.Visibility.LIBRARY);

        assertThat(SampleSteps.class.getDeclaredMethod("inTransaction", Runnable.class).getAnnotationsByType(Around.class))
                .extracting(Around::scope, Around::order)
                .containsExactly(tuple("feature", -1), tuple("scenario", 0));
        assertThat(AroundScenario.class.getAnnotation(Around.class).scope()).isEqualTo("scenario");
        assertThat(SampleSteps.class.getDeclaredMethod("customer", Map.class).getParameters()[0]
                .isAnnotationPresent(Transpose.class)).isTrue();
        assertThat(SampleSteps.class.getDeclaredMethod("convert", Object.class, Type.class)
                .isAnnotationPresent(DefaultConverter.class)).isTrue();
    }
}
