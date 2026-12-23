package io.github.pickleflow.reporting.junitxml;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSessions;
import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.api.RunSnapshot;
import org.jspecify.annotations.Nullable;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Reporter} writing a JUnit XML report ({@code TEST-pickleflow.xml}) when a PickleFlow run completes.
 *
 * <p>Enabled when {@code pickleflow.reporting.junit-xml.enabled=true} or when
 * {@code pickleflow.reporting.junit-xml.output-dir} is configured (unless explicitly disabled).</p>
 */
@ServiceProvider(Reporter.class)
public final class JUnitXmlReporter implements Reporter {

    /** Configuration key enabling or disabling JUnit XML output. */
    public static final String ENABLED_KEY = "pickleflow.reporting.junit-xml.enabled";
    /** Configuration key selecting the JUnit XML output directory. */
    public static final String OUTPUT_DIR_KEY = "pickleflow.reporting.junit-xml.output-dir";
    /** Configuration key selecting the JUnit XML report file name inside the output directory. */
    public static final String FILE_NAME_KEY = "pickleflow.reporting.junit-xml.file-name";
    /** Default directory for JUnit XML reports. */
    public static final String DEFAULT_OUTPUT_DIR = "build/test-results/pickleflow";
    /** Default file name for JUnit XML reports. */
    public static final String DEFAULT_REPORT_FILE = "TEST-pickleflow.xml";

    private final @Nullable Path explicitOutputDir;

    /**
     * Creates a JUnit XML reporter whose output directory is resolved from run configuration.
     */
    public JUnitXmlReporter() {
        this.explicitOutputDir = null;
    }

    /**
     * Creates a JUnit XML reporter always writing to {@code outputDir}.
     *
     * @param outputDir target directory for {@code TEST-pickleflow.xml}
     */
    public JUnitXmlReporter(Path outputDir) {
        this.explicitOutputDir = Objects.requireNonNull(outputDir, "outputDir");
    }

    @Override
    public String id() {
        return "junit-xml";
    }

    @Override
    public boolean enabled(Configuration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        return configuredDir(configuration, OUTPUT_DIR_KEY).isPresent();
    }

    @Override
    public ReportSession open(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        Path outputDir = resolveOutputDir(lifetime);
        String reportFile = resolveReportFile(lifetime);
        return ReportSessions.onComplete(snapshot -> writeReport(snapshot, outputDir, reportFile));
    }

    private String resolveReportFile(Lifetime lifetime) {
        return ReportSessions.configurationOf(lifetime)
                .flatMap(config -> configuredDir(config, FILE_NAME_KEY))
                .orElse(DEFAULT_REPORT_FILE);
    }

    private Path resolveOutputDir(Lifetime lifetime) {
        if (explicitOutputDir != null) {
            return explicitOutputDir;
        }
        Optional<Configuration> config = ReportSessions.configurationOf(lifetime);
        if (config.isPresent()) {
            Optional<String> specific = configuredDir(config.get(), OUTPUT_DIR_KEY);
            if (specific.isPresent()) {
                return Path.of(specific.get());
            }
            Optional<String> shared = configuredDir(config.get(), Reporter.OUTPUT_DIR_KEY);
            if (shared.isPresent()) {
                return Path.of(shared.get());
            }
        }
        return Path.of(DEFAULT_OUTPUT_DIR);
    }

    private static Optional<String> configuredDir(Configuration configuration, String key) {
        return configuration.get(key, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty());
    }

    private void writeReport(RunSnapshot snapshot, Path outputDir, String reportFile)
            throws IOException, XMLStreamException {
        Files.createDirectories(outputDir);
        Path target = outputDir.resolve(reportFile);
        Path temp = Files.createTempFile(outputDir, "TEST-pickleflow-", ".xml.tmp");
        try {
            XMLOutputFactory factory = XMLOutputFactory.newInstance();
            try (OutputStream out = Files.newOutputStream(temp)) {
                XMLStreamWriter xml = factory.createXMLStreamWriter(out, StandardCharsets.UTF_8.name());
                try {
                    xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
                    xml.writeStartElement("testsuites");
                    boolean representedFailure = false;
                    for (RunSnapshot.FeatureSnapshot feature : snapshot.features()) {
                        representedFailure |= writeTestSuite(xml, feature);
                    }
                    if (!representedFailure && snapshot.status() == Status.FAILED) {
                        writeRunFailureSuite(xml, snapshot);
                    }
                    xml.writeEndElement();
                    xml.writeEndDocument();
                } finally {
                    xml.close();
                }
            }
            moveAtomically(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private boolean writeTestSuite(XMLStreamWriter xml, RunSnapshot.FeatureSnapshot feature)
            throws XMLStreamException {
        String suiteName = feature.name();
        RunSnapshot.Counts counts = feature.counts();
        boolean featureFailureCase = !feature.brokenLeaf() && feature.failure() != null && counts.failed() == 0;
        int tests = feature.brokenLeaf() ? 1 : feature.scenarios().size() + (featureFailureCase ? 1 : 0);
        int failures = counts.failed() + (featureFailureCase ? 1 : 0);
        int skipped = counts.skipped() + counts.pending();

        xml.writeStartElement("testsuite");
        xml.writeAttribute("name", sanitize(suiteName));
        xml.writeAttribute("tests", Integer.toString(tests));
        xml.writeAttribute("failures", Integer.toString(failures));
        xml.writeAttribute("errors", "0");
        xml.writeAttribute("skipped", Integer.toString(skipped));
        xml.writeAttribute("time", formatSeconds(feature.duration()));

        if (feature.brokenLeaf()) {
            writeTestCase(xml, suiteName, suiteName, feature.status(), feature.duration(), feature.failure());
        } else {
            for (RunSnapshot.ScenarioSnapshot scenario : feature.scenarios()) {
                writeTestCase(xml, suiteName, scenario.name(), scenario.status(),
                        scenario.duration(), scenario.failure());
            }
            if (featureFailureCase) {
                writeTestCase(xml, suiteName, suiteName, Status.FAILED, feature.duration(), feature.failure());
            }
        }
        xml.writeEndElement();
        return failures > 0;
    }

    /**
     * Records a failure of the run itself (for example an around hook or a lifetime that failed to close) when no
     * feature or scenario already represents it.
     */
    private void writeRunFailureSuite(XMLStreamWriter xml, RunSnapshot snapshot) throws XMLStreamException {
        Duration duration = snapshot.result().duration();
        xml.writeStartElement("testsuite");
        xml.writeAttribute("name", sanitize(snapshot.name()));
        xml.writeAttribute("tests", "1");
        xml.writeAttribute("failures", "1");
        xml.writeAttribute("errors", "0");
        xml.writeAttribute("skipped", "0");
        xml.writeAttribute("time", formatSeconds(duration));
        writeTestCase(xml, snapshot.name(), snapshot.name(), Status.FAILED, duration, snapshot.result().failure());
        xml.writeEndElement();
    }

    private void writeTestCase(XMLStreamWriter xml,
                               String suiteName,
                               String caseName,
                               Status status,
                               Duration duration,
                               @Nullable Throwable failure) throws XMLStreamException {
        xml.writeStartElement("testcase");
        xml.writeAttribute("classname", sanitize(suiteName));
        xml.writeAttribute("name", sanitize(caseName));
        xml.writeAttribute("time", formatSeconds(duration));

        switch (status) {
            case PASSED -> {
                // no nested outcome element for passing testcases
            }
            case FAILED -> {
                xml.writeStartElement("failure");
                if (failure != null) {
                    xml.writeAttribute("type", failure.getClass().getName());
                    String message = failure.getMessage();
                    if (message != null) {
                        xml.writeAttribute("message", sanitize(message));
                    }
                    xml.writeCharacters(sanitize(stackTrace(failure)));
                }
                xml.writeEndElement();
            }
            case PENDING -> {
                xml.writeEmptyElement("skipped");
                String message = failure != null && failure.getMessage() != null
                        ? "pending: " + failure.getMessage() : "pending";
                xml.writeAttribute("message", sanitize(message));
            }
            case SKIPPED -> {
                xml.writeEmptyElement("skipped");
                xml.writeAttribute("message", "skipped");
            }
        }
        xml.writeEndElement();
    }

    private static String formatSeconds(Duration duration) {
        return String.format(Locale.ROOT, "%.3f", duration.toNanos() / 1_000_000_000.0);
    }

    private static String stackTrace(Throwable throwable) {
        StringWriter buffer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(buffer));
        return buffer.toString();
    }

    private static String sanitize(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder clean = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                    int codePoint = Character.toCodePoint(ch, text.charAt(i + 1));
                    if (isValidXmlChar(codePoint)) {
                        clean.appendCodePoint(codePoint);
                    }
                    i += 2;
                    continue;
                }
                i++;
                continue;
            }
            if (Character.isLowSurrogate(ch)) {
                i++;
                continue;
            }
            if (isValidXmlChar(ch)) {
                clean.append(ch);
            }
            i++;
        }
        return clean.toString();
    }

    private static boolean isValidXmlChar(int codePoint) {
        return codePoint == 0x9
                || codePoint == 0xA
                || codePoint == 0xD
                || (codePoint >= 0x20 && codePoint <= 0xD7FF)
                || (codePoint >= 0xE000 && codePoint <= 0xFFFD)
                || (codePoint >= 0x10000 && codePoint <= 0x10FFFF);
    }
}
