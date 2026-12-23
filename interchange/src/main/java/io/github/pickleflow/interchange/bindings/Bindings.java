package io.github.pickleflow.interchange.bindings;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * What wraps or constrains the specifications of a project besides its steps: arounds, observers, tag policies,
 * configurers, locks and pools, each with where it applies, in the language-neutral interchange format
 * ({@code bindings.schema.json}), so that a tool tells which of them a scenario runs with without knowing the
 * language they are written in.
 *
 * @param producer    what wrote it
 * @param fingerprint the fingerprint of the vocabulary written with it; empty when there is none
 * @param bindings    the bindings
 * @since 0.1.0
 */
public record Bindings(String producer, String fingerprint, List<Binding> bindings) {

    /** The version of the format written. */
    public static final int FORMAT = 1;

    /** Where the JSON schema of the format is, on the class path of this module. */
    public static final String SCHEMA = "/io/github/pickleflow/interchange/bindings/bindings.schema.json";

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Bindings {
        Objects.requireNonNull(producer, "producer");
        Objects.requireNonNull(fingerprint, "fingerprint");
        bindings = List.copyOf(bindings);
    }

    /** What a binding is. */
    public enum Kind {
        /** Code wrapping the nodes of a scope: running around, before or after them. */
        AROUND,
        /** Code observing the run's events. */
        OBSERVER,
        /** What a tag makes of the scenarios carrying it, such as retrying them. */
        POLICY,
        /** Code configuring the scenarios a tag or a query picks before they run. */
        CONFIGURER,
        /** A resource the scenarios carrying a tag hold while they run, shared or alone. */
        LOCK,
        /** A pool of permits limiting how many scenarios carrying a tag run at once. */
        POOL
    }

    /**
     * A binding: the fields its kind has are given, the others empty or 0.
     *
     * @param kind             what it is
     * @param id               an opaque id, unique in the document
     * @param where            a PickleFlow query the nodes it applies to match; empty for every node
     * @param tag              the tag it is bound to, its name without {@code @}: it applies to what carries the tag;
     *                         empty when it is bound by {@code where} alone
     * @param scope            for an around, the nodes it wraps, such as {@code scenario} or {@code step}
     * @param phase            for an around, {@code around}, {@code before} or {@code after}
     * @param order            lower runs first, outermost
     * @param featureDirectories the directories, relative to a features root, whose feature files alone it applies
     *                         to, {@code ""} naming the root itself; empty for every feature
     * @param resource         for a lock or pool, its name; empty when each tag names its own by its {@code value}
     *                         attribute
     * @param access           for a lock, {@code read} or {@code write}, unless {@code accessAttribute} says
     * @param accessAttribute  for a lock, the tag attribute saying {@code READ} or {@code WRITE}; empty when none does
     * @param size             for a pool, how many permits it has
     * @param observes         for an observer, the events it observes, as the producer names them
     * @param source           where it is declared; {@code null} when not known
     */
    public record Binding(Kind kind, String id, String where, String tag, String scope, String phase, int order,
                          List<String> featureDirectories, String resource, String access, String accessAttribute,
                          int size, String observes, @Nullable Source source) {

        /**
         * @throws NullPointerException     if a component but the source is {@code null}
         * @throws IllegalArgumentException if the id is blank
         */
        public Binding {
            Objects.requireNonNull(kind, "kind");
            if (Objects.requireNonNull(id, "id").isBlank()) {
                throw new IllegalArgumentException("a binding needs an id");
            }
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(tag, "tag");
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(phase, "phase");
            featureDirectories = List.copyOf(featureDirectories);
            Objects.requireNonNull(resource, "resource");
            Objects.requireNonNull(access, "access");
            Objects.requireNonNull(accessAttribute, "accessAttribute");
            Objects.requireNonNull(observes, "observes");
        }

        /**
         * @param kind what it is
         * @param id   its id
         * @return a binding with no field but those, for the {@code with} methods to fill in
         */
        public static Binding of(Kind kind, String id) {
            return new Binding(kind, id, "", "", "", "", 0, List.of(), "", "", "", 0, "", null);
        }

        /**
         * @param where the query it applies to
         * @return it with {@code where}
         */
        public Binding withWhere(String where) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param tag the tag it is bound to
         * @return it with {@code tag}
         */
        public Binding withTag(String tag) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param scope the scope an around wraps
         * @param phase {@code around}, {@code before} or {@code after}
         * @return it with them
         */
        public Binding withScope(String scope, String phase) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param order lower first
         * @return it with {@code order}
         */
        public Binding withOrder(int order) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param featureDirectories the directories whose feature files alone it applies to
         * @return it with {@code featureDirectories}
         */
        public Binding withFeatureDirectories(List<String> featureDirectories) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param resource a lock's or pool's name; empty when the tag's {@code value} names it
         * @param access   a lock's access; empty for a pool
         * @param size     a pool's permits; 0 for a lock
         * @return it with them
         */
        public Binding withResource(String resource, String access, int size) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param accessAttribute the tag attribute saying a lock's access
         * @return it with {@code accessAttribute}
         */
        public Binding withAccessAttribute(String accessAttribute) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param observes the events an observer observes
         * @return it with {@code observes}
         */
        public Binding withObserves(String observes) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }

        /**
         * @param source where it is declared
         * @return it with {@code source}
         */
        public Binding withSource(@Nullable Source source) {
            return new Binding(kind, id, where, tag, scope, phase, order, featureDirectories, resource, access,
                    accessAttribute, size, observes, source);
        }
    }

    /**
     * Where a binding is declared, as the vocabulary places step definitions.
     *
     * @param uri    the file: relative to the bindings file, or absolute
     * @param line   its 1-based line; 0 when not known
     * @param column its 1-based column; 0 when not known
     * @param symbol what declares it, as the producer names it; empty when not known
     */
    public record Source(String uri, int line, int column, String symbol) {

        /**
         * @throws NullPointerException     if a component is {@code null}
         * @throws IllegalArgumentException if the uri is blank
         */
        public Source {
            if (Objects.requireNonNull(uri, "uri").isBlank()) {
                throw new IllegalArgumentException("a source needs a uri");
            }
            Objects.requireNonNull(symbol, "symbol");
        }
    }

    /**
     * @return it as plain data, with the current {@value #FORMAT} format version
     */
    public Map<String, Object> write() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("format", FORMAT);
        data.put("producer", producer);
        if (!fingerprint.isEmpty()) {
            data.put("fingerprint", fingerprint);
        }
        List<Map<String, Object>> written = new ArrayList<>();
        for (Binding binding : bindings) {
            written.add(write(binding));
        }
        data.put("bindings", written);
        return data;
    }

    /**
     * @param binding a binding
     * @return it as plain data, the fields its kind does not have left out
     */
    public static Map<String, Object> write(Binding binding) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("kind", binding.kind().name().toLowerCase(Locale.ROOT));
        item.put("id", binding.id());
        putText(item, "where", binding.where());
        putText(item, "tag", binding.tag());
        putText(item, "scope", binding.scope());
        putText(item, "phase", binding.phase());
        if (binding.order() != 0) {
            item.put("order", binding.order());
        }
        if (!binding.featureDirectories().isEmpty()) {
            item.put("featureDirectories", binding.featureDirectories());
        }
        putText(item, "resource", binding.resource());
        putText(item, "access", binding.access());
        putText(item, "accessAttribute", binding.accessAttribute());
        if (binding.kind() == Kind.POOL && binding.size() < 1) {
            throw new IllegalArgumentException("pool binding '" + binding.id() + "' needs size >= 1");
        }
        if (binding.size() > 0) {
            item.put("size", binding.size());
        }
        putText(item, "observes", binding.observes());
        Source source = binding.source();
        if (source != null) {
            Map<String, Object> place = new LinkedHashMap<>();
            place.put("uri", source.uri());
            if (source.line() > 0) {
                place.put("line", source.line());
            }
            if (source.column() > 0) {
                place.put("column", source.column());
            }
            putText(place, "symbol", source.symbol());
            item.put("source", place);
        }
        return item;
    }

    private static void putText(Map<String, Object> item, String name, String value) {
        if (!value.isEmpty()) {
            item.put(name, value);
        }
    }

    /**
     * What reading a document gave.
     *
     * @param bindings the document, holding the bindings that could be read
     * @param problems what could not be read, each naming where; empty when all was read
     */
    public record Reading(Bindings bindings, List<String> problems) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Reading {
            Objects.requireNonNull(bindings, "bindings");
            problems = List.copyOf(problems);
        }
    }

    /**
     * Reads a document as a tool does: fields it does not know are ignored, and a binding that cannot be read, such
     * as one of a kind a later version adds, is left out and told of.
     *
     * @param data the document as plain data, as a JSON library parses it
     * @return what was read
     * @throws IllegalArgumentException if it is no bindings document of format {@value #FORMAT}
     */
    public static Reading read(@Nullable Object data) {
        if (!(data instanceof Map<?, ?> document)) {
            throw new IllegalArgumentException("a bindings document is an object");
        }
        if (!(document.get("format") instanceof Number format) || format.doubleValue() != FORMAT) {
            throw new IllegalArgumentException("not bindings of format " + FORMAT + ": " + document.get("format"));
        }
        List<Binding> bindings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Object rawProducer = document.get("producer");
        if (!(rawProducer instanceof String producerText) || producerText.isBlank()) {
            problems.add("producer: missing or blank");
        }
        List<?> entries = document.get("bindings") instanceof List<?> list ? list : List.of();
        for (int i = 0; i < entries.size(); i++) {
            try {
                bindings.add(binding(entries.get(i)));
            } catch (RuntimeException e) {
                problems.add("bindings[" + i + "]: " + e.getMessage());
            }
        }
        return new Reading(new Bindings(text(document.get("producer")), text(document.get("fingerprint")), bindings),
                problems);
    }

    private static Binding binding(@Nullable Object data) {
        if (!(data instanceof Map<?, ?> item)) {
            throw new IllegalArgumentException("a binding is an object");
        }
        Kind kind = Kind.valueOf(text(item.get("kind")).toUpperCase(Locale.ROOT));
        Source source = null;
        if (item.get("source") instanceof Map<?, ?> place) {
            source = new Source(text(place.get("uri")), number(place.get("line")), number(place.get("column")),
                    text(place.get("symbol")));
        }
        return new Binding(kind, text(item.get("id")), text(item.get("where")), text(item.get("tag")),
                text(item.get("scope")), text(item.get("phase")), number(item.get("order")),
                texts(item.get("featureDirectories")), text(item.get("resource")), text(item.get("access")),
                text(item.get("accessAttribute")), number(item.get("size")), text(item.get("observes")), source);
    }

    private static String text(@Nullable Object data) {
        return data instanceof String text ? text : "";
    }

    private static List<String> texts(@Nullable Object data) {
        if (!(data instanceof List<?> list)) {
            return List.of();
        }
        List<String> texts = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException("featureDirectories holds text alone");
            }
            texts.add(text);
        }
        return texts;
    }

    private static int number(@Nullable Object data) {
        if (data == null) {
            return 0;
        }
        if (data instanceof Number number && number.doubleValue() == number.intValue()) {
            return number.intValue();
        }
        throw new IllegalArgumentException("expected whole number, got: " + data);
    }
}
