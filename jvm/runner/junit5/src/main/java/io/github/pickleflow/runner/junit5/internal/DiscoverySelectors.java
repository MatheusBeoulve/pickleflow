package io.github.pickleflow.runner.junit5.internal;

import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Node;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.ClassSelector;
import org.junit.platform.engine.discovery.ClasspathResourceSelector;
import org.junit.platform.engine.discovery.ClasspathRootSelector;
import org.junit.platform.engine.discovery.DirectorySelector;
import org.junit.platform.engine.discovery.FilePosition;
import org.junit.platform.engine.discovery.FileSelector;
import org.junit.platform.engine.discovery.ModuleSelector;
import org.junit.platform.engine.discovery.PackageNameFilter;
import org.junit.platform.engine.discovery.PackageSelector;
import org.junit.platform.engine.discovery.UniqueIdSelector;
import org.junit.platform.engine.discovery.UriSelector;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static io.github.pickleflow.runner.junit5.PickleFlowTestEngine.ENGINE_ID;

/**
 * What a discovery request selects: the specifications its class, module and specification selectors name, and the
 * nodes its file, resource, package, directory, position and unique id selectors name.
 */
public final class DiscoverySelectors {

    /** The {@code :line@scenario#duplicate} suffix of a node id. */
    private static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

    private DiscoverySelectors() {}

    /** Names of specification classes a {@code specification} unique-id selector targets on its own. */
    public static Set<String> specificationSelectors(EngineDiscoveryRequest request, UniqueId engineId) {
        Set<String> names = new LinkedHashSet<>();
        for (UniqueIdSelector selector : request.getSelectorsByType(UniqueIdSelector.class)) {
            UniqueId uniqueId = selector.getUniqueId();
            if (!uniqueId.getEngineId().map(ENGINE_ID::equals).orElse(false) || uniqueId.equals(engineId)) {
                continue;
            }
            List<UniqueId.Segment> segments = uniqueId.getSegments();
            if (!segments.isEmpty() && "specification".equals(segments.get(segments.size() - 1).getType())) {
                names.add(segments.get(segments.size() - 1).getValue());
            }
        }
        return names;
    }

    /** The features of one specification that survived filtering, and whether its selected container is shown. */
    public record SpecPlan(ExecutableSpecification specification, Container plan, boolean classLevel) {}

    public static List<ExecutableSpecification> executionSpecs(
            Map<Class<?>, ExecutableSpecification> wholeSpecs,
            Map<Class<?>, ExecutableSpecification> nodeSpecs) {
        Map<Class<?>, ExecutableSpecification> all = new LinkedHashMap<>(wholeSpecs);
        all.putAll(nodeSpecs);
        return List.copyOf(all.values());
    }

    public static boolean isBroadSelectorRequest(EngineDiscoveryRequest request, UniqueId engineId) {
        if (request.getSelectorsByType(DiscoverySelector.class).isEmpty()) {
            return true;
        }
        if (!request.getSelectorsByType(ClasspathRootSelector.class).isEmpty()) {
            return true;
        }
        return request.getSelectorsByType(UniqueIdSelector.class).stream()
                .anyMatch(selector -> selector.getUniqueId().equals(engineId));
    }

    public static boolean hasNodeSelector(EngineDiscoveryRequest request, UniqueId engineId) {
        if (!request.getSelectorsByType(FileSelector.class).isEmpty()
                || !request.getSelectorsByType(UriSelector.class).isEmpty()
                || !request.getSelectorsByType(ClasspathResourceSelector.class).isEmpty()
                || !request.getSelectorsByType(PackageSelector.class).isEmpty()
                || !request.getSelectorsByType(DirectorySelector.class).isEmpty()) {
            return true;
        }
        return request.getSelectorsByType(UniqueIdSelector.class).stream()
                .map(UniqueIdSelector::getUniqueId)
                .anyMatch(id -> !id.equals(engineId) && id.getEngineId().map(ENGINE_ID::equals).orElse(false));
    }

    public static List<ExecutableSpecification> serviceLoaderSpecifications(ClassLoader loader) {
        List<ExecutableSpecification> specs = new ArrayList<>();
        for (ExecutableSpecification spec : ServiceLoader.load(ExecutableSpecification.class, loader)) {
            specs.add(spec);
        }
        return specs;
    }

    public static boolean passesClassFilters(ExecutableSpecification spec, List<ClassNameFilter> filters) {
        String className = spec.getClass().getName();
        for (ClassNameFilter filter : filters) {
            if (!filter.apply(className).included()) {
                return false;
            }
        }
        return true;
    }

    public static boolean matchesModule(ExecutableSpecification spec, List<ModuleSelector> selectors) {
        if (selectors.isEmpty()) {
            return false;
        }
        Module module = spec.getClass().getModule();
        if (!module.isNamed()) {
            return false;
        }
        for (ModuleSelector selector : selectors) {
            if (module.getName().equals(selector.getModuleName())) {
                return true;
            }
        }
        return false;
    }

    public static List<ExecutableSpecification> collectSpecificationClasses(EngineDiscoveryRequest request) {
        List<ExecutableSpecification> specs = new ArrayList<>();
        for (ClassSelector selector : request.getSelectorsByType(ClassSelector.class)) {
            Class<?> candidate;
            try {
                candidate = selector.getJavaClass();
            } catch (RuntimeException ignored) {
                continue;
            }
            if (ExecutableSpecification.class.isAssignableFrom(candidate)
                    && !candidate.isInterface()
                    && !Modifier.isAbstract(candidate.getModifiers())) {
                try {
                    var ctor = candidate.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    specs.add((ExecutableSpecification) ctor.newInstance());
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(
                            "Cannot instantiate ExecutableSpecification " + candidate.getName(), e);
                }
            }
        }
        return specs;
    }

    public static Predicate<Node> buildSelectorPredicate(EngineDiscoveryRequest request, UniqueId engineId) {
        List<FileSelector> fileSelectors = request.getSelectorsByType(FileSelector.class);
        List<UriSelector> uriSelectors = request.getSelectorsByType(UriSelector.class);
        List<ClasspathResourceSelector> resourceSelectors = request.getSelectorsByType(ClasspathResourceSelector.class);
        List<PackageSelector> packageSelectors = request.getSelectorsByType(PackageSelector.class);
        List<DirectorySelector> directorySelectors = request.getSelectorsByType(DirectorySelector.class);
        List<UniqueIdSelector> uniqueIdSelectors = request.getSelectorsByType(UniqueIdSelector.class).stream()
                .filter(selector -> !selector.getUniqueId().equals(engineId)
                        && selector.getUniqueId().getEngineId().map(ENGINE_ID::equals).orElse(false))
                .toList();

        if (fileSelectors.isEmpty() && uriSelectors.isEmpty()
                && resourceSelectors.isEmpty() && packageSelectors.isEmpty()
                && directorySelectors.isEmpty() && uniqueIdSelectors.isEmpty()) {
            return node -> true;
        }

        return node -> matchesFile(node, fileSelectors)
                || matchesUri(node, uriSelectors)
                || matchesResource(node, resourceSelectors)
                || matchesPackage(node, packageSelectors)
                || matchesDirectory(node, directorySelectors)
                || matchesUniqueId(node, uniqueIdSelectors);
    }

    private static boolean matchesFile(Node node, List<FileSelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        Path nodePath = Path.of(uri).normalize().toAbsolutePath();
        for (FileSelector selector : selectors) {
            Path selectorPath = selector.getPath().normalize().toAbsolutePath();
            boolean fileMatches = nodePath.equals(selectorPath);
            if (!fileMatches && Files.exists(nodePath) && Files.exists(selectorPath)) {
                try {
                    fileMatches = Files.isSameFile(nodePath, selectorPath);
                } catch (IOException ignored) {
                    // Treat inaccessible paths as non-matching.
                }
            }
            if (fileMatches && matchesPosition(node, selector.getPosition().orElse(null))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesUri(Node node, List<UriSelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null) {
            return false;
        }
        for (UriSelector selector : selectors) {
            if (uri.equals(selector.getUri())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesResource(Node node, List<ClasspathResourceSelector> selectors) {
        String nodeId = node.descriptor().id();
        URI uri = node.descriptor().uri();
        for (ClasspathResourceSelector selector : selectors) {
            String resource = selector.getClasspathResourceName();
            boolean resourceMatches = nodeId.equals(resource) || nodeId.startsWith(resource + ":")
                    || (uri != null && uri.toString().endsWith("/" + resource));
            if (resourceMatches && matchesPosition(node, selector.getPosition().orElse(null))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPosition(Node node,
                                           @Nullable FilePosition position) {
        if (position == null) {
            return true;
        }
        int targetLine = position.getLine();
        Descriptor.Kind kind = node.descriptor().kind();
        if (kind != Descriptor.Kind.STEP && node.descriptor().location().line() == targetLine) {
            return true;
        }
        if (kind == Descriptor.Kind.SCENARIO && node instanceof Container container) {
            return containsStepAtLine(container, targetLine);
        }
        return false;
    }

    private static boolean containsStepAtLine(Container container, int line) {
        for (Node child : container.children()) {
            if (child.descriptor().kind() == Descriptor.Kind.STEP
                    && child.descriptor().location().line() == line) {
                return true;
            }
            if (child instanceof Container nested && containsStepAtLine(nested, line)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPackage(Node node, List<PackageSelector> selectors) {
        if (selectors.isEmpty()) {
            return false;
        }
        String featurePackage = FeaturePaths.packageOf(featurePath(node));
        for (PackageSelector selector : selectors) {
            String wanted = selector.getPackageName();
            if (wanted.isEmpty() || featurePackage.equals(wanted) || featurePackage.startsWith(wanted + ".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesDirectory(Node node, List<DirectorySelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        Path nodePath = Path.of(uri).normalize().toAbsolutePath();
        for (DirectorySelector selector : selectors) {
            Path directory = selector.getPath().normalize().toAbsolutePath();
            if (nodePath.startsWith(directory) || isRealPathUnder(nodePath, directory)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRealPathUnder(Path file, Path directory) {
        try {
            return Files.exists(file) && Files.exists(directory)
                    && file.toRealPath().startsWith(directory.toRealPath());
        } catch (IOException ignored) {
            return false;
        }
    }

    public static boolean matchesPackageNameFilters(Node node, List<PackageNameFilter> filters) {
        if (filters.isEmpty()) {
            return true;
        }
        String featurePackage = FeaturePaths.packageOf(featurePath(node));
        for (PackageNameFilter filter : filters) {
            if (!filter.apply(featurePackage).included()) {
                return false;
            }
        }
        return true;
    }

    /** The feature file path a node id begins with, without its line, scenario and duplicate suffix. */
    private static String featurePath(Node node) {
        return ID_SUFFIX.matcher(node.descriptor().id()).replaceFirst("");
    }

    public static Container mergePlans(List<Container> plans) {
        Container first = plans.get(0);
        if (plans.size() == 1) {
            return first;
        }
        List<Node> children = new ArrayList<>();
        for (Container plan : plans) {
            children.addAll(plan.children());
        }
        return new Container(first.descriptor(), first.parallelism(), first.onChildFailure(), first.policies(),
                first.arounds(), first.constraints(), children);
    }

    private static boolean matchesUniqueId(Node node, List<UniqueIdSelector> selectors) {
        String nodeId = node.descriptor().id();
        for (UniqueIdSelector selector : selectors) {
            UniqueId uniqueId = selector.getUniqueId();
            if (!uniqueId.getEngineId().map(ENGINE_ID::equals).orElse(false)) {
                continue;
            }
            List<UniqueId.Segment> segments = uniqueId.getSegments();
            if (!segments.isEmpty() && segments.get(segments.size() - 1).getValue().equals(nodeId)) {
                return true;
            }
        }
        return false;
    }
}
