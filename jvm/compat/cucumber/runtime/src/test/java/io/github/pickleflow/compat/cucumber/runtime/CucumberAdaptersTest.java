package io.github.pickleflow.compat.cucumber.runtime;

import io.cucumber.java.Scenario;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CucumberAdaptersTest {

    private record Told(String type, Map<String, Value> data, @Nullable Content content) {
    }

    @Test
    void whatAHookAttachesOrLogsIsPublishedOfTheScenario() {
        List<Told> told = new ArrayList<>();
        Scenario scenario = CucumberAdapters.afterScenario(new RecordingExecution(told), null);

        scenario.attach(new byte[] {1, 2, 3}, "image/png", "screenshot");
        scenario.attach("{\"ok\":true}", "application/json", null);
        scenario.log("paid");

        assertThat(told).containsExactly(
                new Told(Published.ATTACHMENT, Map.of("name", new Value.Text("screenshot")),
                        new Content("image/png", new Content.Binary(new byte[] {1, 2, 3}))),
                new Told(Published.ATTACHMENT, Map.of(),
                        new Content("application/json", new Content.Text("{\"ok\":true}"))),
                new Told(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("paid"))));
        assertThat(scenario.getName()).isEqualTo("Paying");
    }

    private static final class RecordingExecution implements Execution {

        private final List<Told> told;
        private final Node node = new Leaf(new Descriptor("pay.feature:3", Descriptor.Kind.SCENARIO, "Paying",
                "scenario", null, new Location(3, 3), List.of()), List.of(), List.of(), List.of(), lifetime -> { });

        private final Lifetime lifetime = TestLifetime.root();

        RecordingExecution(List<Told> told) {
            this.told = told;
        }

        @Override
        public Node node() {
            return node;
        }

        @Override
        public Lifetime lifetime() {
            return lifetime;
        }

        @Override
        public void publish(String type, Map<String, Value> data, @Nullable Content content) {
            told.add(new Told(type, data, content));
        }

        @Override
        public void onRunEnd(AutoCloseable resource) {
            // nothing runs here
        }

        @Override
        public void proceed() {
            // nothing runs here
        }

        @Override
        public void proceed(Lifetime lifetime) {
            // nothing runs here
        }
    }
}
