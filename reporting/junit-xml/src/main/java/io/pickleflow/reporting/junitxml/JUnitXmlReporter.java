package io.pickleflow.reporting.junitxml;

import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link EventListener} writing a JUnit XML report ({@code TEST-pickleflow.xml}) when a PickleFlow run completes.
 */
public final class JUnitXmlReporter implements EventListener {

    private static final String REPORT_FILE = "TEST-pickleflow.xml";

    private final Path outputDir;
    private final Map<String, Completed> completedById = new ConcurrentHashMap<>();

    /**
     * Creates a JUnit XML reporter writing to {@code outputDir}.
     *
     * @param outputDir target directory for {@code TEST-pickleflow.xml}
     */
    public JUnitXmlReporter(Path outputDir) {
        this.outputDir = Objects.requireNonNull(outputDir, "outputDir");
    }

    @Override
    public void on(Event event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof Completed completed) {
            completedById.put(completed.node().descriptor().id(), completed);
            if (completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                writeReport(completed.node());
            }
        }
    }

    private void writeReport(Node runNode) {
        try {
            Files.createDirectories(outputDir);
            Path target = outputDir.resolve(REPORT_FILE);
            XMLOutputFactory factory = XMLOutputFactory.newInstance();
            try (OutputStream out = Files.newOutputStream(target)) {
                XMLStreamWriter xml = factory.createXMLStreamWriter(out, StandardCharsets.UTF_8.name());
                try {
                    xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
                    xml.writeStartElement("testsuites");
                    if (runNode instanceof Container runContainer) {
                        for (Node feature : runContainer.children()) {
                            writeTestSuite(xml, feature);
                        }
                    }
                    xml.writeEndElement();
                    xml.writeEndDocument();
                } finally {
                    xml.close();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed writing JUnit XML report to " + outputDir, e);
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Failed serializing JUnit XML report", e);
        }
    }

    private void writeTestSuite(XMLStreamWriter xml, Node featureNode) throws XMLStreamException {
        Descriptor featureDescriptor = featureNode.descriptor();
        String suiteName = labelOf(featureDescriptor);
        List<Node> cases = new ArrayList<>();
        if (featureNode instanceof Leaf) {
            cases.add(featureNode);
        } else {
            collectScenarios(featureNode, cases);
        }
        int failures = 0;
        int skipped = 0;
        for (Node testCase : cases) {
            Status status = statusOf(testCase);
            if (status == Status.FAILED) {
                failures++;
            } else if (status == Status.SKIPPED || status == Status.PENDING) {
                skipped++;
            }
        }
        Completed featureCompleted = completedById.get(featureDescriptor.id());
        Duration duration = featureCompleted != null ? featureCompleted.result().duration() : Duration.ZERO;

        xml.writeStartElement("testsuite");
        xml.writeAttribute("name", sanitize(suiteName));
        xml.writeAttribute("tests", Integer.toString(cases.size()));
        xml.writeAttribute("failures", Integer.toString(failures));
        xml.writeAttribute("errors", "0");
        xml.writeAttribute("skipped", Integer.toString(skipped));
        xml.writeAttribute("time", formatSeconds(duration));

        for (Node testCase : cases) {
            writeTestCase(xml, suiteName, testCase);
        }
        xml.writeEndElement();
    }

    private void writeTestCase(XMLStreamWriter xml, String suiteName, Node testNode) throws XMLStreamException {
        Descriptor descriptor = testNode.descriptor();
        Completed completed = completedById.get(descriptor.id());
        Result result = completed != null ? completed.result() : new Result(Status.SKIPPED, null, Duration.ZERO);

        xml.writeStartElement("testcase");
        xml.writeAttribute("classname", sanitize(suiteName));
        xml.writeAttribute("name", sanitize(labelOf(descriptor)));
        xml.writeAttribute("time", formatSeconds(result.duration()));

        switch (result.status()) {
            case PASSED -> {
                // no nested outcome element for passing testcases
            }
            case FAILED -> {
                Throwable failure = result.failure();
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
                Throwable failure = result.failure();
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

    private Status statusOf(Node node) {
        Completed completed = completedById.get(node.descriptor().id());
        return completed != null ? completed.result().status() : Status.SKIPPED;
    }

    private static void collectScenarios(Node node, List<Node> scenarios) {
        if (node.descriptor().kind() == Descriptor.Kind.SCENARIO) {
            scenarios.add(node);
            return;
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                collectScenarios(child, scenarios);
            }
        }
    }

    private static String labelOf(Descriptor descriptor) {
        return descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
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
