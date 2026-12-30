package io.github.pickleflow.compat.maven;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;

import java.io.File;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs a Cucumber project's own Maven build on PickleFlow, its files unchanged: a core extension, loaded with
 * {@code -Dmaven.ext.class.path}, that adds to each module, once Maven has read them, PickleFlow's JUnit Platform engine
 * and Cucumber compatibility to its tests, and the PickleFlow Maven plugin's indexing of its main and test glue. The
 * build leaves Cucumber's engine out with {@code -Dsurefire.excludeJUnit5Engines=cucumber,junit-platform-suite}.
 *
 * <p>User properties: {@code pickleflow.version}, required; {@code pickleflow.compat.skip}, the artifact ids of
 * modules left as they are.</p>
 *
 * <p>For the CI compatibility suite only: never published.</p>
 */
public final class PickleFlowSwap extends AbstractMavenLifecycleParticipant {

    private static final String GROUP = "io.github.pickleflow";
    private static final String CUCUMBER_SPRING = "cucumber-spring";

    @Override
    public void afterProjectsRead(MavenSession session) {
        String version = session.getUserProperties().getProperty("pickleflow.version");
        if (version == null || version.isBlank()) {
            throw new IllegalStateException("PickleFlowSwap needs -Dpickleflow.version=<the PickleFlow version>");
        }
        Set<String> skipped = new HashSet<>(Arrays.asList(
                session.getUserProperties().getProperty("pickleflow.compat.skip", "").split(",")));
        Map<String, MavenProject> modules = new HashMap<>();
        for (MavenProject project : session.getProjects()) {
            modules.put(project.getGroupId() + ":" + project.getArtifactId(), project);
        }
        for (MavenProject project : session.getProjects()) {
            if ("pom".equals(project.getPackaging()) || skipped.contains(project.getArtifactId())) {
                continue;
            }
            swap(project, version, usesCucumberSpring(project, modules, new HashSet<>()));
        }
    }

    /** Whether a module depends on cucumber-spring, itself or through the build's other modules. */
    private static boolean usesCucumberSpring(MavenProject project, Map<String, MavenProject> modules,
                                              Set<String> seen) {
        for (Dependency dependency : project.getDependencies()) {
            if (CUCUMBER_SPRING.equals(dependency.getArtifactId())) {
                return true;
            }
            String key = dependency.getGroupId() + ":" + dependency.getArtifactId();
            MavenProject module = modules.get(key);
            if (module != null && seen.add(key) && usesCucumberSpring(module, modules, seen)) {
                return true;
            }
        }
        return false;
    }

    private static void swap(MavenProject project, String version, boolean spring) {
        boolean hasTests = new File(project.getBasedir(), "src/test").isDirectory();
        if (hasTests) {
            project.getModel().addDependency(dependency("pickleflow-starter-standalone-junit5", version, "test"));
            project.getModel().addDependency(dependency("pickleflow-compat-cucumber-runtime", version, "test"));
            if (spring) {
                project.getModel().addDependency(dependency("pickleflow-starter-spring-boot-test", version, "test"));
            }
        }
        Plugin plugin = new Plugin();
        plugin.setGroupId(GROUP);
        plugin.setArtifactId("pickleflow-maven-plugin");
        plugin.setVersion(version);
        plugin.addDependency(dependency("pickleflow-compat-cucumber-runtime", version, null));
        if (new File(project.getBasedir(), "src/main/java").isDirectory()) {
            plugin.addExecution(execution("pickleflow-index-main", "index-main"));
        }
        if (hasTests) {
            plugin.addExecution(execution("pickleflow-index", "index"));
        }
        if (!plugin.getExecutions().isEmpty()) {
            project.getBuild().addPlugin(plugin);
        }
    }

    private static Dependency dependency(String artifactId, String version, String scope) {
        Dependency dependency = new Dependency();
        dependency.setGroupId(GROUP);
        dependency.setArtifactId(artifactId);
        dependency.setVersion(version);
        if (scope != null) {
            dependency.setScope(scope);
        }
        return dependency;
    }

    private static PluginExecution execution(String id, String goal) {
        PluginExecution execution = new PluginExecution();
        execution.setId(id);
        execution.setGoals(List.of(goal));
        return execution;
    }
}
