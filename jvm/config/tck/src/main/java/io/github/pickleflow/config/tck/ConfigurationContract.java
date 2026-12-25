package io.github.pickleflow.config.tck;

import io.github.pickleflow.config.api.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The configuration contract: what every {@link Configuration} does with the same properties, whatever reads them.
 * An implementation's test extends this class and gives a configuration holding the properties each test names, as
 * a properties file or the run's overrides would give them: as text.
 *
 * <pre>{@code
 * class SmallRyeConfigurationContractTest extends ConfigurationContract {
 *     @Override
 *     protected Configuration newConfiguration(Map<String, String> properties) {
 *         return SmallRyeConfiguration.defaults(getClass().getClassLoader(), properties);
 *     }
 * }
 * }</pre>
 *
 * <p>The rules every configuration keeps, whatever its framework would do alone:</p>
 * <ul>
 *     <li>An empty value is no value: as if the key were absent, though it still hides what a lower layer gives.</li>
 *     <li>Text converts to the types PickleFlow reads its own settings as: {@link String} as it is, and, the space
 *     around it ignored, {@link Integer}, {@link Long}, {@link Double}, {@link Boolean} from {@code true},
 *     {@code false}, {@code yes}, {@code no}, {@code on}, {@code off}, {@code 1} or {@code 0} in any case,
 *     {@link Duration} in ISO-8601 (a framework may read more forms) and {@link Path}.</li>
 *     <li>A value that does not convert, or a type nothing converts to, fails with a {@link ClassCastException} that
 *     names the key; never a value made up, such as {@code false}, nor no value.</li>
 *     <li>A list is the text split at commas, each element trimmed, empty ones left out, and converted as a value
 *     is; it cannot be changed.</li>
 * </ul>
 *
 * <p>A configuration that is {@link AutoCloseable} is closed after its test.</p>
 */
public abstract class ConfigurationContract {

    private final List<Configuration> made = new ArrayList<>();

    /**
     * @param properties what the configuration holds, by key
     * @return a new configuration holding {@code properties}, and what an empty environment adds
     */
    protected abstract Configuration newConfiguration(Map<String, String> properties);

    private Configuration with(Map<String, String> properties) {
        Configuration configuration = newConfiguration(properties);
        made.add(configuration);
        return configuration;
    }

    @AfterEach
    void closeWhatWasMade() throws Exception {
        for (Configuration configuration : made) {
            if (configuration instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
        made.clear();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Absent keys
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void anAbsentKeyHasNoValueNoElementsAndItsDefault() {
        Configuration configuration = with(Map.of("tck.present", "here"));

        assertThat(configuration.get("tck.absent", String.class)).isEmpty();
        assertThat(configuration.get("tck.absent", Integer.class)).isEmpty();
        assertThat(configuration.getList("tck.absent", String.class)).isEmpty();
        assertThat(configuration.getOrDefault("tck.absent", Integer.class, 7)).isEqualTo(7);
        assertThat(configuration.getOrDefault("tck.present", String.class, "default")).isEqualTo("here");
    }

    // ------------------------------------------------------------------------------------------------------------
    // Values
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void textIsReadAsItIs() {
        Configuration configuration = with(Map.of("tck.text", "Olá, PickleFlow"));

        assertThat(configuration.get("tck.text", String.class)).contains("Olá, PickleFlow");
    }

    @Test
    void textIsConvertedToTheTypesPickleFlowReads() {
        Configuration configuration = with(Map.of(
                "tck.int", "42",
                "tck.long", "9000000000",
                "tck.double", "2.5",
                "tck.true", "true",
                "tck.false", "false",
                "tck.duration", "PT1M30S",
                "tck.path", "build/reports"));

        assertThat(configuration.get("tck.int", Integer.class)).contains(42);
        assertThat(configuration.get("tck.long", Long.class)).contains(9_000_000_000L);
        assertThat(configuration.get("tck.double", Double.class)).contains(2.5);
        assertThat(configuration.get("tck.true", Boolean.class)).contains(true);
        assertThat(configuration.get("tck.false", Boolean.class)).contains(false);
        assertThat(configuration.get("tck.duration", Duration.class)).contains(Duration.ofSeconds(90));
        assertThat(configuration.get("tck.path", Path.class)).contains(Path.of("build/reports"));
    }

    @Test
    void aBooleanIsReadFromTheWordsForYesAndNoInAnyCase() {
        Configuration configuration = with(Map.of(
                "tck.a", "TRUE", "tck.b", "Yes", "tck.c", "on", "tck.d", "1",
                "tck.e", "False", "tck.f", "NO", "tck.g", "off", "tck.h", "0"));

        for (String key : List.of("tck.a", "tck.b", "tck.c", "tck.d")) {
            assertThat(configuration.get(key, Boolean.class)).as(key).contains(true);
        }
        for (String key : List.of("tck.e", "tck.f", "tck.g", "tck.h")) {
            assertThat(configuration.get(key, Boolean.class)).as(key).contains(false);
        }
    }

    @Test
    void numbersAroundWhichThereIsSpaceAreRead() {
        Configuration configuration = with(Map.of("tck.int", " 42 ", "tck.flag", " true "));

        assertThat(configuration.get("tck.int", Integer.class)).contains(42);
        assertThat(configuration.get("tck.flag", Boolean.class)).contains(true);
    }

    @Test
    void textThatIsNoValueOfTheTypeFails() {
        Configuration configuration = with(Map.of(
                "tck.word", "many",
                "tck.flag", "maybe",
                "tck.duration", "soon"));

        assertThatThrownBy(() -> configuration.get("tck.word", Integer.class))
                .isInstanceOf(ClassCastException.class).hasMessageContaining("tck.word");
        assertThatThrownBy(() -> configuration.get("tck.word", Long.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> configuration.get("tck.word", Double.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> configuration.get("tck.flag", Boolean.class))
                .isInstanceOf(ClassCastException.class).hasMessageContaining("tck.flag");
        assertThatThrownBy(() -> configuration.get("tck.duration", Duration.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> configuration.getOrDefault("tck.word", Integer.class, 1))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void aTypeNothingConvertsToFails() {
        Configuration configuration = with(Map.of("tck.text", "anything"));

        assertThatThrownBy(() -> configuration.get("tck.text", Unconvertible.class))
                .isInstanceOf(ClassCastException.class).hasMessageContaining("tck.text");
    }

    @Test
    void anEmptyValueIsNoValue() {
        Configuration configuration = with(Map.of("tck.empty", ""));

        assertThat(configuration.get("tck.empty", String.class)).isEmpty();
        assertThat(configuration.get("tck.empty", Integer.class)).isEmpty();
        assertThat(configuration.getOrDefault("tck.empty", Integer.class, 7)).isEqualTo(7);
        assertThat(configuration.getList("tck.empty", String.class)).isEmpty();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Lists
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void aListIsTheTextSplitAtCommasTrimmedWithoutEmptyElements() {
        Configuration configuration = with(Map.of(
                "tck.tags", "smoke, fast ,,checkout",
                "tck.one", "smoke",
                "tck.numbers", "1, 2,3",
                "tck.flags", "yes, off",
                "tck.durations", "PT1S,PT2M"));

        assertThat(configuration.getList("tck.tags", String.class)).containsExactly("smoke", "fast", "checkout");
        assertThat(configuration.getList("tck.one", String.class)).containsExactly("smoke");
        assertThat(configuration.getList("tck.numbers", Integer.class)).containsExactly(1, 2, 3);
        assertThat(configuration.getList("tck.flags", Boolean.class)).containsExactly(true, false);
        assertThat(configuration.getList("tck.durations", Duration.class))
                .containsExactly(Duration.ofSeconds(1), Duration.ofMinutes(2));
    }

    @Test
    void aListWithAnElementThatIsNoValueOfTheTypeFails() {
        Configuration configuration = with(Map.of("tck.numbers", "1,many,3", "tck.flags", "yes,maybe"));

        assertThatThrownBy(() -> configuration.getList("tck.numbers", Integer.class))
                .isInstanceOf(ClassCastException.class).hasMessageContaining("tck.numbers");
        assertThatThrownBy(() -> configuration.getList("tck.flags", Boolean.class))
                .isInstanceOf(ClassCastException.class).hasMessageContaining("tck.flags");
    }

    @Test
    void aListCannotBeChanged() {
        Configuration configuration = with(Map.of("tck.tags", "smoke,fast"));

        List<String> tags = configuration.getList("tck.tags", String.class);

        assertThatThrownBy(() -> tags.add("slow")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> configuration.getList("tck.absent", String.class).add("slow"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Arguments
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void nullArgumentsAreRefused() {
        Configuration configuration = with(Map.of("tck.text", "anything"));

        assertThatThrownBy(() -> configuration.get(null, String.class)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> configuration.get("tck.text", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> configuration.getList(null, String.class))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> configuration.getList("tck.text", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> configuration.getOrDefault("tck.absent", String.class, null))
                .isInstanceOf(NullPointerException.class);
    }

    /** A type no configuration converts text to. */
    public static final class Unconvertible {
        private Unconvertible() {}
    }
}
