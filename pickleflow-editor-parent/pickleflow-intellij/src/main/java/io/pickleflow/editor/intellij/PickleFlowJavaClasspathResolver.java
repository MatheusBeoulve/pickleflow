package io.pickleflow.editor.intellij;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderEnumerator;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.io.URLUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Resolves module compilation output directories, library JARs, and source roots using IntelliJ's Java project model.
 */
public final class PickleFlowJavaClasspathResolver implements PickleFlowClasspathResolver {

    @Override
    public @Nullable String resolveClasspath(@NotNull Project project) {
        Set<String> paths = new LinkedHashSet<>();
        for (VirtualFile file : OrderEnumerator.orderEntries(project)
                .recursively()
                .withoutSdk()
                .classes()
                .getRoots()) {
            String localPath = toLocalPath(file);
            if (localPath != null) {
                paths.add(localPath);
            }
        }
        return paths.isEmpty() ? null : String.join(File.pathSeparator, paths);
    }

    @Override
    public @Nullable String resolveSourcepath(@NotNull Project project) {
        Set<String> paths = new LinkedHashSet<>();
        for (Module module : ModuleManager.getInstance(project).getModules()) {
            for (VirtualFile root : ModuleRootManager.getInstance(module).getSourceRoots(true)) {
                String localPath = toLocalPath(root);
                if (localPath != null) {
                    paths.add(localPath);
                }
            }
        }
        return paths.isEmpty() ? null : String.join(File.pathSeparator, paths);
    }

    static @Nullable String toLocalPath(@NotNull VirtualFile file) {
        String path = file.getPath();
        int jarSep = path.indexOf(URLUtil.JAR_SEPARATOR);
        if (jarSep >= 0) {
            path = path.substring(0, jarSep);
        }
        return path.isBlank() ? null : path;
    }
}
