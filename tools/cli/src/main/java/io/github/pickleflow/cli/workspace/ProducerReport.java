package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * A producer's diagnostics report, as the workspace read it: what a producer (an annotation processor, a Python
 * collector) found wrong in a language the CLI does not know, its places named relative to the workspace root.
 *
 * @param file        where it was read
 * @param producer    who wrote it
 * @param freshness   whether it was found with the vocabulary loaded now
 * @param diagnostics what it found wrong, its relative URIs relative to the workspace root
 * @param problems    what in it could not be read
 */
public record ProducerReport(Path file, String producer, Freshness freshness,
                             List<DiagnosticReport.Diagnostic> diagnostics, List<String> problems) {

    /** Whether a report was found with the vocabulary loaded now, by its fingerprint. */
    public enum Freshness {
        /** Its fingerprint is a loaded vocabulary's: it tells of the glue as it is. */
        CURRENT,
        /** Its fingerprint is no loaded vocabulary's: the glue changed since; rebuild to refresh it. */
        STALE,
        /** It has no fingerprint to tell. */
        UNKNOWN
    }

    /**
     * Copies the lists.
     */
    public ProducerReport {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(producer, "producer");
        Objects.requireNonNull(freshness, "freshness");
        diagnostics = List.copyOf(diagnostics);
        problems = List.copyOf(problems);
    }
}
