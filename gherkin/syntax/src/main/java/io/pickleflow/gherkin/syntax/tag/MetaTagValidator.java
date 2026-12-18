package io.pickleflow.gherkin.syntax.tag;

import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.Literals;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.SyntaxElement;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.TokenKind;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Checks tags against the {@link TagType}s that declare them: where each may go, whether it may repeat, and whether
 * its attributes fit, by the rules binding uses ({@link TagValues}). It checks the tags of features
 * ({@link #validate(Feature)}), or of a syntax tree that may hold errors ({@link #validate(SyntaxTree)}), as editors
 * do, with the same messages. It needs no class: tag types are data.
 *
 * <pre>{@code
 * List<MetaTagViolation> problems = MetaTagValidator.of(vocabulary.tagTypes()).validate(features);
 * }</pre>
 *
 * <p>A tag type {@linkplain TagType#required() required} on a kind of element is reported on every such element that
 * neither carries it nor is enclosed by one that does ({@link Problem#META_TAG_MISSING}).</p>
 *
 * <p>A tag is found by any of its type's {@linkplain TagType#names() names} (its aliases included) and by the names
 * {@linkplain #alias(String, TagType) added} to the validator, such as translations.
 * Tags no type declares are ignored, unless the validator is {@linkplain #strict() strict}: then only tags with a
 * schema are accepted, or, with {@link #strict(boolean) strict(true)}, also plain flag tags such as {@code @smoke}.
 * Validators are immutable and thread-safe.</p>
 *
 * @since 0.1.0
 */
public final class MetaTagValidator {

    private enum Strictness { OFF, ALLOW_FLAGS, ALL }

    /**
     * A problem with the tag at {@code index} of an element's tags; {@code key} names the tag attribute it is about,
     * {@code null} when it is about the whole tag.
     */
    private record Finding(MetaTagViolation.Kind kind, Problem problem, Diagnostic.Severity severity, int index,
                           String tag, @Nullable String key, Map<String, String> arguments,
                           Map<String, List<String>> lists) {

        Finding(MetaTagViolation.Kind kind, Problem problem, int index, String tag, String... arguments) {
            this(kind, problem, problem.severity(), index, tag, null, Diagnostic.argumentMap(withTag(tag, arguments)),
                    Map.of());
        }

        Finding(MetaTagViolation.Kind kind, Problem problem, Diagnostic.Severity severity, int index, String tag,
                String... arguments) {
            this(kind, problem, severity, index, tag, null, Diagnostic.argumentMap(withTag(tag, arguments)),
                    Map.of());
        }

        static Finding ofAttribute(Problem problem, int index, String tag, String key, Map<String, List<String>> lists,
                                   String... arguments) {
            return new Finding(MetaTagViolation.Kind.INVALID, problem, problem.severity(), index, tag, key,
                    Diagnostic.argumentMap(withTag(tag, arguments)), lists);
        }

        /** This finding, with the list argument {@code name}. */
        Finding withList(String name, List<String> items) {
            Map<String, List<String>> more = new LinkedHashMap<>(lists);
            more.put(name, items);
            return new Finding(kind, problem, severity, index, tag, key, arguments, more);
        }

        String message() {
            return problem.message(arguments, lists);
        }

        private static String[] withTag(String tag, String... arguments) {
            String[] all = new String[arguments.length + 2];
            all[0] = "tag";
            all[1] = tag;
            System.arraycopy(arguments, 0, all, 2, arguments.length);
            return all;
        }
    }

    private final Map<String, List<TagType>> types;
    private final Strictness strictness;
    private final Diagnostic.Severity strictSeverity;
    private final @Nullable ValueSyntax valueSyntax;

    private MetaTagValidator(Map<String, List<TagType>> types, Strictness strictness,
                             Diagnostic.Severity strictSeverity, @Nullable ValueSyntax valueSyntax) {
        this.types = types;
        this.strictness = strictness;
        this.strictSeverity = strictSeverity;
        this.valueSyntax = valueSyntax;
    }

    /**
     * @param tagTypes the tag types tags are checked against
     * @return a validator ignoring tags they do not declare
     */
    public static MetaTagValidator of(Collection<TagType> tagTypes) {
        Map<String, List<TagType>> types = new LinkedHashMap<>();
        for (TagType type : tagTypes) {
            Objects.requireNonNull(type, "tagTypes holds no null");
            for (String name : type.names()) {
                register(types, name, type);
            }
        }
        return new MetaTagValidator(copy(types), Strictness.OFF, Diagnostic.Severity.ERROR, null);
    }

    /**
     * @param name a further name the tag of {@code type} may be written with, such as a translation
     * @param type a tag type this validator knows
     * @return a validator also finding {@code type} by {@code name}
     * @throws IllegalArgumentException if {@code type} is unknown here
     */
    public MetaTagValidator alias(String name, TagType type) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (types.values().stream().noneMatch(list -> list.contains(type))) {
            throw new IllegalArgumentException("@" + type.name() + " is not one of this validator's tag types");
        }
        Map<String, List<TagType>> more = new LinkedHashMap<>(types.size());
        types.forEach((k, v) -> more.put(k, new ArrayList<>(v)));
        register(more, name, type);
        return new MetaTagValidator(copy(more), strictness, strictSeverity, valueSyntax);
    }

    /**
     * Configures runtime placeholder and expression delimiters recognized during static validation of uninterpolated
     * syntax trees (so dynamic tag attributes defer type checks until runtime), or {@code null} for strict checking.
     *
     * @param valueSyntax placeholder/expression syntax, or {@code null}
     * @return a validator using {@code valueSyntax}
     */
    public MetaTagValidator valueSyntax(@Nullable ValueSyntax valueSyntax) {
        return new MetaTagValidator(types, strictness, strictSeverity, valueSyntax);
    }

    /** An immutable copy; {@code Map.of()} when empty, since TeaVM's {@code Map.copyOf} of an empty map fails on get. */
    private static Map<String, List<TagType>> copy(Map<String, List<TagType>> types) {
        if (types.isEmpty()) {
            return Map.of();
        }
        Map<String, List<TagType>> frozen = new LinkedHashMap<>(types.size());
        types.forEach((k, v) -> frozen.put(k, List.copyOf(v)));
        return Map.copyOf(frozen);
    }

    private static void register(Map<String, List<TagType>> types, String name, TagType type) {
        List<TagType> entries = types.computeIfAbsent(key(name), ignored -> new ArrayList<>(1));
        if (!entries.contains(type)) {
            entries.add(type);
        }
    }

    /**
     * @return a validator accepting only tags that have a schema
     */
    public MetaTagValidator strict() {
        return strict(false, Diagnostic.Severity.ERROR);
    }

    /**
     * @param allowFlags whether plain flag tags without attributes (such as {@code @smoke}) are still accepted
     * @return a validator reporting tags without a schema
     */
    public MetaTagValidator strict(boolean allowFlags) {
        return strict(allowFlags, Diagnostic.Severity.ERROR);
    }

    /**
     * Returns a strict validator reporting non-provided tag information with the given severity.
     *
     * @param severity severity assigned to unknown tags and unknown attributes in strict mode
     * @return a validator reporting tags and attributes without schema declarations at {@code severity}
     */
    public MetaTagValidator strict(Diagnostic.Severity severity) {
        return strict(false, severity);
    }

    /**
     * Returns a strict validator reporting non-provided tag information with the given flag policy and severity.
     *
     * @param allowFlags whether plain flag tags without attributes (such as {@code @smoke}) are still accepted
     * @param severity   severity assigned to unknown tags and unknown attributes in strict mode
     * @return a validator reporting non-provided tag information at {@code severity}
     */
    public MetaTagValidator strict(boolean allowFlags, Diagnostic.Severity severity) {
        Objects.requireNonNull(severity, "severity");
        return new MetaTagValidator(types, allowFlags ? Strictness.ALLOW_FLAGS : Strictness.ALL, severity, valueSyntax);
    }

    /**
     * Returns the severity used when reporting non-provided tag information in strict mode.
     *
     * @return strict finding severity
     */
    public Diagnostic.Severity strictSeverity() {
        return strictSeverity;
    }

    /**
     * @param features features to check
     * @return the violations, in document order
     */
    public List<MetaTagViolation> validate(Collection<Feature> features) {
        Objects.requireNonNull(features, "features");
        if (types.isEmpty() && strictness == Strictness.OFF) {
            return List.of();
        }
        List<MetaTagViolation> violations = new ArrayList<>();
        for (Feature feature : features) {
            violations.addAll(validate(feature));
        }
        return violations;
    }

    /**
     * @param feature a feature to check
     * @return the violations, in document order
     */
    public List<MetaTagViolation> validate(Feature feature) {
        Objects.requireNonNull(feature, "feature");
        if (types.isEmpty() && strictness == Strictness.OFF) {
            return List.of();
        }
        List<MetaTagViolation> violations = new ArrayList<>();
        URI source = feature.sourceUri();
        check(feature.tags(), MetaTarget.FEATURE, source, feature.line(), violations);
        List<String> featureTags = names(List.of(), feature.tags());
        checkRequired(featureTags, MetaTarget.FEATURE, source, feature.line(), feature.column(), violations);
        for (Scenario scenario : feature.scenarios()) {
            check(scenario, source, featureTags, violations);
        }
        for (Rule rule : feature.rules()) {
            check(rule.tags(), MetaTarget.RULE, source, rule.line(), violations);
            List<String> ruleTags = names(featureTags, rule.tags());
            checkRequired(ruleTags, MetaTarget.RULE, source, rule.line(), rule.column(), violations);
            for (Scenario scenario : rule.scenarios()) {
                check(scenario, source, ruleTags, violations);
            }
        }
        return violations;
    }

    /**
     * Checks the tags of every feature, rule, scenario and examples of a tree, which may hold errors: a tag holding
     * an error is left to the syntax errors.
     *
     * @param tree a syntax tree
     * @return the problems, in text order, each at its tag: the {@code META_TAG_} {@link Problem}s
     */
    public List<Diagnostic> validate(SyntaxTree tree) {
        Objects.requireNonNull(tree, "tree");
        if (types.isEmpty() && strictness == Strictness.OFF) {
            return List.of();
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        check(tree, tree.root(), List.of(), diagnostics);
        diagnostics.sort(Comparator.comparingInt(Diagnostic::offset));
        return diagnostics;
    }

    /**
     * Checks the tags of {@code node} and of the elements in it; {@code inherited} names the tags in effect from the
     * elements enclosing it.
     */
    private void check(SyntaxTree tree, SyntaxNode node, List<String> inherited, List<Diagnostic> diagnostics) {
        MetaTarget target = switch (node.kind()) {
            case FEATURE -> MetaTarget.FEATURE;
            case RULE -> MetaTarget.RULE;
            case SCENARIO -> MetaTarget.SCENARIO;
            case EXAMPLES -> MetaTarget.EXAMPLES;
            default -> null;
        };
        if (target != null && node.node(NodeKind.TAGS) != null) {
            List<Tag> tags = new ArrayList<>();
            List<SyntaxNode> nodes = new ArrayList<>();
            for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
                for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                    try {
                        if (!TagNodes.hasError(tag)) {
                            tags.add(TagNodes.tag(tree, tag));
                            nodes.add(tag);
                        }
                    } catch (Literals.LiteralException e) {
                        // a literal the syntax errors already report; the tag is left to them
                    }
                }
            }
            for (Finding finding : findings(tags, target)) {
                SyntaxNode at = nodes.get(finding.index());
                SyntaxElement value = finding.key() != null ? value(at, finding.key()) : null;
                SyntaxElement marked = value != null ? value : at;
                diagnostics.add(new Diagnostic(finding.problem(), finding.arguments(), marked.offset(), marked.end(),
                        List.of(), finding.severity(), finding.lists()));
            }
        }
        List<String> inEffect = inherited;
        if (target != null) {
            List<String> own = new ArrayList<>();
            for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
                for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                    SyntaxToken name = tag.token(TokenKind.TAG);
                    if (name != null) {
                        own.add(name.text());
                    }
                }
            }
            inEffect = concat(inherited, own);
            SyntaxToken keyword = node.keyword();
            if (keyword != null) {
                for (TagType type : missing(inEffect, target)) {
                    diagnostics.add(new Diagnostic(Problem.META_TAG_MISSING,
                            Diagnostic.argumentMap("tag", type.name(), "target", target.name()), keyword.offset(),
                            keyword.end(), List.of(), Problem.META_TAG_MISSING.severity()));
                }
            }
        }
        switch (node.kind()) {
            case FILE, FEATURE, RULE, SCENARIO, ERROR -> {
                for (SyntaxNode child : node.nodes()) {
                    check(tree, child, inEffect, diagnostics);
                }
            }
            default -> {
                // steps, tables, docstrings, tags and descriptions hold no tagged elements
            }
        }
    }

    /** The value a tag node gives the attribute {@code key}: after its {@code =}, or the lone value for {@code value}. */
    private static @Nullable SyntaxElement value(SyntaxNode tag, String key) {
        SyntaxNode arguments = tag.node(NodeKind.ARGUMENTS);
        if (arguments == null) {
            return null;
        }
        for (SyntaxNode attribute : arguments.nodes(NodeKind.ATTRIBUTE)) {
            SyntaxToken name = attribute.token(TokenKind.WORD);
            if (name != null && name.text().equals(key)) {
                boolean afterEquals = false;
                for (SyntaxElement child : attribute.children()) {
                    if (afterEquals && !(child instanceof SyntaxToken token && token.kind().isTrivia())) {
                        return child;
                    }
                    afterEquals |= child instanceof SyntaxToken token && token.kind() == TokenKind.EQUALS;
                }
            }
        }
        if (key.equals("value") && arguments.nodes(NodeKind.ATTRIBUTE).isEmpty()) {
            for (SyntaxElement child : arguments.children()) {
                if (child instanceof SyntaxNode || (child instanceof SyntaxToken token && !token.kind().isTrivia()
                        && token.kind() != TokenKind.LPAREN && token.kind() != TokenKind.RPAREN
                        && token.kind() != TokenKind.COMMA)) {
                    return child;
                }
            }
        }
        return null;
    }

    private void check(Scenario scenario, @Nullable URI featureSource, List<String> inherited,
                       List<MetaTagViolation> violations) {
        URI source = scenario.sourceUri() != null ? scenario.sourceUri() : featureSource;
        check(scenario.tags(), MetaTarget.SCENARIO, source, scenario.line(), violations);
        List<String> scenarioTags = names(inherited, scenario.tags());
        checkRequired(scenarioTags, MetaTarget.SCENARIO, source, scenario.line(), scenario.column(), violations);
        for (Examples examples : scenario.examples()) {
            check(examples.tags(), MetaTarget.EXAMPLES, source, examples.line(), violations);
            checkRequired(names(scenarioTags, examples.tags()), MetaTarget.EXAMPLES, source, examples.line(),
                    examples.column(), violations);
        }
    }

    /** Reports, at the element, each tag type required on {@code target} that none of {@code inEffect} names. */
    private void checkRequired(List<String> inEffect, MetaTarget target, @Nullable URI source, int line, int column,
                               List<MetaTagViolation> violations) {
        for (TagType type : missing(inEffect, target)) {
            String message = Problem.META_TAG_MISSING.message(
                    Diagnostic.argumentMap("tag", type.name(), "target", target.name()));
            violations.add(new MetaTagViolation(MetaTagViolation.Kind.MISSING, type.name(), target, source, line,
                    column, message));
        }
    }

    /**
     * The tag types required on {@code target} that none of {@code inEffect}, the names of the tags in effect for an
     * element, finds; ordered by name. A name finding several types counts for each of them.
     */
    private List<TagType> missing(List<String> inEffect, MetaTarget target) {
        Set<TagType> required = new HashSet<>();
        for (List<TagType> named : types.values()) {
            for (TagType type : named) {
                if (type.requiredOn(target)) {
                    required.add(type);
                }
            }
        }
        if (required.isEmpty()) {
            return List.of();
        }
        for (String name : inEffect) {
            List<TagType> found = types.get(key(name));
            if (found != null) {
                found.forEach(required::remove);
            }
        }
        return required.stream().sorted(Comparator.comparing(TagType::name).thenComparing(TagType::id)).toList();
    }

    /** {@code inherited} followed by the names of {@code tags}. */
    private static List<String> names(List<String> inherited, List<Tag> tags) {
        List<String> names = new ArrayList<>(inherited);
        for (Tag tag : tags) {
            names.add(tag.nameWithoutPrefix());
        }
        return names;
    }

    private static List<String> concat(List<String> first, List<String> second) {
        if (second.isEmpty()) {
            return first;
        }
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private void check(List<Tag> tags, MetaTarget target, @Nullable URI source, int elementLine,
                       List<MetaTagViolation> violations) {
        for (Finding finding : findings(tags, target)) {
            Tag tag = tags.get(finding.index());
            int line = tag.line() > 0 ? tag.line() : elementLine;
            int column = tag.line() > 0 ? tag.column() : 0;
            violations.add(new MetaTagViolation(finding.kind(), finding.tag(), target, source, line, column,
                    finding.message()));
        }
    }

    /** The problems of one element's tags, in their order. */
    private List<Finding> findings(List<Tag> tags, MetaTarget target) {
        List<Finding> findings = new ArrayList<>();
        Set<TagType> seen = new HashSet<>();
        for (int index = 0; index < tags.size(); index++) {
            Tag tag = tags.get(index);
            String name = tag.nameWithoutPrefix();
            List<TagType> matches = types.get(key(name));
            if (matches == null || matches.isEmpty()) {
                if (strictness == Strictness.ALL || (strictness == Strictness.ALLOW_FLAGS && tag.isAnnotation())) {
                    findings.add(new Finding(MetaTagViolation.Kind.UNKNOWN, Problem.META_TAG_UNKNOWN, strictSeverity,
                            index, name));
                }
                continue;
            }
            if (matches.size() > 1) {
                findings.add(new Finding(MetaTagViolation.Kind.AMBIGUOUS, Problem.META_TAG_AMBIGUOUS, index, name)
                        .withList("types", matches.stream().map(TagType::id).toList()));
                continue;
            }
            TagType type = matches.get(0);
            if (!type.targets().contains(target)) {
                findings.add(new Finding(MetaTagViolation.Kind.NOT_ALLOWED_HERE, Problem.META_TAG_NOT_ALLOWED_HERE, index,
                        name, "target", target.name())
                        .withList("allowed", type.targets().stream().map(MetaTarget::name).toList()));
            }
            if (!seen.add(type) && !type.repeatable()) {
                findings.add(new Finding(MetaTagViolation.Kind.REPEATED, Problem.META_TAG_REPEATED, index, name));
            }
            List<String> unknown = TagValues.unknownAttributes(type, tag);
            Diagnostic.Severity unknownAttrSeverity = strictness != Strictness.OFF
                    ? strictSeverity : Problem.META_TAG_UNKNOWN_ATTRIBUTE.severity();
            for (String attribute : unknown) {
                findings.add(new Finding(MetaTagViolation.Kind.UNKNOWN_ATTRIBUTE, Problem.META_TAG_UNKNOWN_ATTRIBUTE,
                        unknownAttrSeverity, index, name, "attribute", attribute));
            }
            List<TagValues.AttributeProblem> problems = unknown.isEmpty()
                    ? TagValues.problems(type, tag, valueSyntax) : List.of();
            for (TagValues.AttributeProblem problem : problems) {
                if (problem.missing()) {
                    findings.add(new Finding(MetaTagViolation.Kind.INVALID, Problem.META_TAG_ATTRIBUTE_MISSING, index, name,
                            "attribute", problem.attribute()));
                } else {
                    findings.add(Finding.ofAttribute(Problem.META_TAG_ATTRIBUTE_INVALID, index, name, problem.key(),
                            Map.of("allowed", problem.allowed()), "attribute", problem.attribute(), "expected",
                            problem.expected(), "found", problem.found(), "reason", problem.reason()));
                }
            }
            if (unknown.isEmpty() && problems.isEmpty()) {
                if (valueSyntax == null) {
                    try {
                        TagValues.values(type, tag);
                    } catch (MetaTagException e) {
                        findings.add(new Finding(MetaTagViolation.Kind.INVALID, Problem.META_TAG_INVALID, index, name,
                                "reason", e.getMessage()));
                    }
                } else {
                    String conflict = TagValues.aliasConflict(type, tag, valueSyntax).orElse(null);
                    if (conflict != null) {
                        findings.add(new Finding(MetaTagViolation.Kind.INVALID, Problem.META_TAG_INVALID, index, name,
                                "reason", conflict));
                    }
                }
            }
            if (type.deprecated()) {
                findings.add(new Finding(MetaTagViolation.Kind.DEPRECATED, Problem.META_TAG_DEPRECATED, index, name,
                        "reason", type.deprecatedReason()));
            }
        }
        return findings;
    }

    /** Tag names compare ignoring case and a leading {@code @}, as {@link Tag#matchesName(String)} does. */
    private static String key(String name) {
        String bare = name.startsWith("@") ? name.substring(1) : name;
        return bare.toLowerCase(Locale.ROOT);
    }
}
