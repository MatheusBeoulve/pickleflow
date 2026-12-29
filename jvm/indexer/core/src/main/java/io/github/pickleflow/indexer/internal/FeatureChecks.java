package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.Reaches;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.StepAction;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.tree.BuildProblem;
import io.github.pickleflow.platform.tree.TreeBuilder;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.MethodInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks the feature files against the glue, as a run would build them: what would not parse, or not run, is an
 * error or a warning of the build.
 */
public final class FeatureChecks {

    private FeatureChecks() {}

    private static final StepAction NO_STEP = (lifetime, values, argument) -> { };
    private static final Middleware NO_MIDDLEWARE = Execution::proceed;

    private record FileResult(boolean clean, List<String> errors, List<String> warnings,
                              List<DiagnosticReport.Diagnostic> diagnostics) {}

    public static boolean checkFeatures(List<FeatureFinder.FeatureFile> files, Glue<ClassInfo, MethodInfo> glue,
                                         String project, GherkinDialects dialects, GherkinVocabulary declared,
                                         boolean parallel,
                                         List<String> errors, List<String> warnings,
                                         List<DiagnosticReport.Diagnostic> diagnostics) {
        TreeBuilder builder = new TreeBuilder(validationSteps(glue.steps()), parameterTypes(glue),
                validationArounds(glue), validationTags(glue.tags()));
        Map<String, GherkinLanguage> languages = new ConcurrentHashMap<>();
        List<FileResult> results = (parallel && files.size() > 1 ? files.parallelStream() : files.stream())
                .map(file -> checkOneFile(file, glue, project, dialects, declared, builder, languages))
                .toList();
        boolean clean = true;
        for (FileResult result : results) {
            clean &= result.clean();
            errors.addAll(result.errors());
            warnings.addAll(result.warnings());
            diagnostics.addAll(result.diagnostics());
        }
        return clean;
    }

    private static FileResult checkOneFile(FeatureFinder.FeatureFile file, Glue<ClassInfo, MethodInfo> glue,
                                           String project, GherkinDialects dialects, GherkinVocabulary declared,
                                           TreeBuilder builder, Map<String, GherkinLanguage> languages) {
        List<String> fileErrors = new ArrayList<>();
        List<String> fileWarnings = new ArrayList<>();
        List<DiagnosticReport.Diagnostic> fileDiags = new ArrayList<>();
        String featurePackage = FeaturePaths.packageOf(file.path());
        GherkinLanguage language = languages.computeIfAbsent(featurePackage, pkg -> {
            List<StepType> reaching = glue.steps().stream()
                    .filter(s -> Reaches.reaches(s.reach(), project, pkg))
                    .map(GlueStep::stepType)
                    .toList();
            return GherkinLanguage.builder()
                    .vocabulary(GherkinVocabulary.builder()
                            .dialects(dialects)
                            .stepTypes(reaching)
                            .tagTypes(glue.tags().stream().map(TagDeclaration::type).toList())
                            .replaceParameterTypes(GlueQueries.parameterTypes(glue, project, pkg))
                            .docStringTypes(GlueQueries.docStringTypes(glue, project, pkg))
                            .build())
                    .stepMatcher(builder.matcher(pkg))
                    .build();
        });
        List<Feature> features;
        String text = file.text();
        boolean fromText = text != null;
        if (text != null) {
            SyntaxTree tree = language.parse(text);
            boolean clean = true;
            for (Diagnostic diagnostic : language.diagnostics(tree)) {
                boolean error = diagnostic.severity() == Diagnostic.Severity.ERROR;
                clean &= !error;
                String msg = file.path() + ":" + tree.line(diagnostic.offset()) + ":" + tree.column(diagnostic.offset())
                        + ": " + diagnostic.message() + " [" + InterchangeDiagnostics.OWNER + "/"
                        + diagnostic.problem() + "]";
                if (error) {
                    fileErrors.add(msg);
                } else {
                    fileWarnings.add(msg);
                }
                fileDiags.add(InterchangeDiagnostics.of(diagnostic, tree, file.uri().toASCIIString(), declared));
            }
            if (!clean) {
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
            try {
                features = GherkinParser.features(tree, file.uri());
            } catch (GherkinException e) {
                String msg = file.path() + ": " + e.getMessage();
                fileErrors.add(msg);
                fileDiags.add(new DiagnosticReport.Diagnostic(JvmProblem.FEATURE_UNREADABLE.code(),
                        DiagnosticReport.Severity.ERROR, msg, null, Map.of(), List.of()));
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
        } else {
            features = file.features();
            MetaTagValidator validator = MetaTagValidator.of(glue.tags().stream()
                    .map(TagDeclaration::type)
                    .toList());
            boolean clean = true;
            for (MetaTagViolation violation : validator.validate(features)) {
                boolean warning = violation.kind() == MetaTagViolation.Kind.DEPRECATED;
                clean &= warning;
                String msg = file.path() + ": " + violation.message();
                if (warning) {
                    fileWarnings.add(msg);
                } else {
                    fileErrors.add(msg);
                }
                DiagnosticReport.Region region = violation.line() > 0
                        ? new DiagnosticReport.Region(violation.line(), Math.max(1, violation.column()),
                                violation.line(), Math.max(1, violation.column()))
                        : null;
                fileDiags.add(new DiagnosticReport.Diagnostic(
                        warning ? "gherkin/DEPRECATED_TAG" : "gherkin/INVALID_TAG",
                        warning ? DiagnosticReport.Severity.WARNING : DiagnosticReport.Severity.ERROR,
                        violation.message(), new DiagnosticReport.Location(file.uri().toASCIIString(), region),
                        Map.of(), List.of()));
            }
            if (!clean) {
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
        }
        boolean clean = true;
        TreeBuilder.Built built = builder.build(file.path(), file.uri(), features, fromText);
        for (BuildProblem problem : built.problems()) {
            if (problem.kind() == BuildProblem.Kind.WARNING) {
                fileWarnings.add(problem.toString());
            } else {
                fileErrors.add(problem.toString());
                clean = false;
            }
            DiagnosticReport.Region region = problem.line() > 0
                    ? new DiagnosticReport.Region(problem.line(), Math.max(1, problem.column()),
                            problem.line(), Math.max(1, problem.column()))
                    : null;
            DiagnosticReport.Location location = new DiagnosticReport.Location(file.uri().toASCIIString(), region);
            fileDiags.add(new DiagnosticReport.Diagnostic(problem.code(),
                    problem.kind() == BuildProblem.Kind.WARNING
                            ? DiagnosticReport.Severity.WARNING : DiagnosticReport.Severity.ERROR,
                    problem.message(), location, problem.arguments(), List.of(), problem.lists()));
        }
        return new FileResult(clean, fileErrors, fileWarnings, fileDiags);
    }

    private static List<StepDefinition> validationSteps(List<GlueStep<ClassInfo, MethodInfo>> steps) {
        return steps.stream()
                .map(s -> new StepDefinition(s.stepType(), s.filter(), Reaches.featurePackage(s.reach()),
                        GlueQueries.docStringTypes(s), NO_STEP, List.of()))
                .toList();
    }

    private static List<ParameterTypeDefinition> parameterTypes(Glue<ClassInfo, MethodInfo> glue) {
        List<ParameterTypeDefinition> list = new ArrayList<>();
        for (Converter<ClassInfo, MethodInfo> c : glue.converters()) {
            if (c.kind() == ConverterKind.PARAMETER_TYPE && c.parameterType() != null) {
                list.add(new ParameterTypeDefinition(c.parameterType(), Reaches.featurePackage(c.reach())));
            }
        }
        return list;
    }

    private static List<AroundDefinition> validationArounds(Glue<ClassInfo, MethodInfo> glue) {
        return glue.hooks().stream()
                .map(a -> new AroundDefinition(a.owner().simpleName() + "." + a.method().name(), a.scope(), a.order(),
                        a.filter(), Reaches.featurePackage(a.reach()), NO_MIDDLEWARE, List.of(),
                        Around.Phase.valueOf(a.phase().name()), AsmTypes.methodName(a.method())))
                .toList();
    }

    private static List<TagDefinition> validationTags(List<TagDeclaration<ClassInfo>> tags) {
        return tags.stream()
                .map(tag -> new TagDefinition(tag.type(), tag.resource(), tag.pool(),
                        tag.policy() == null ? null : new TagDefinition.Policy(tag.policy().order(),
                                tag.policy().filter(), written -> {
                                    TagValues.values(tag.type(), written);
                                    return NO_MIDDLEWARE;
                                }),
                        tag.configurers().stream()
                                .map(cfg -> new TagDefinition.ConfigurerBinding(cfg.order(), cfg.filter(), written -> {
                                    TagValues.values(tag.type(), written);
                                    return execution -> { };
                                }))
                                .toList()))
                .toList();
    }
}
