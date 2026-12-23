package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.interchange.bindings.Bindings;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * A producer's bindings document as the CLI read it: its sources named as the CLI names places, relative to the
 * workspace root, and whether it is of the build the loaded vocabularies are of.
 *
 * @param file      the document
 * @param producer  what wrote it; empty when it could not be read
 * @param freshness whether its fingerprint is a loaded vocabulary's
 * @param bindings  the bindings that could be read
 * @param problems  what could not be read
 * @param featureRoots the feature roots of the vocabulary of its fingerprint, absolute: its bindings apply to the
 *                     feature files under them; empty when that vocabulary names none, or none is loaded
 */
public record ProducerBindings(Path file, String producer, ProducerReport.Freshness freshness,
                               List<Bindings.Binding> bindings, List<String> problems, List<Path> featureRoots) {

    /**
     * Copies the lists.
     */
    public ProducerBindings {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(producer, "producer");
        Objects.requireNonNull(freshness, "freshness");
        bindings = List.copyOf(bindings);
        problems = List.copyOf(problems);
        featureRoots = List.copyOf(featureRoots);
    }
}
