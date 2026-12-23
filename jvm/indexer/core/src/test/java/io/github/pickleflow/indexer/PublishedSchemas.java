package io.github.pickleflow.indexer;

import com.networknt.schema.Error;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Validates files emitted by {@link PickleFlowIndexer} against the published Draft 2020-12 interchange schemas. */
final class PublishedSchemas {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PublishedSchemas() {}

    static List<Error> errors(Class<?> owner, String resource, Path file) {
        try (InputStream schema = Objects.requireNonNull(owner.getResourceAsStream(resource), resource)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema)
                    .validate(JSON.readTree(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
