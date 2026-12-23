package io.github.pickleflow.cli.workspace;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Background {@link WatchService} marking a {@link WorkspaceIndex} dirty whenever feature files, vocabulary JSON
 * manifests, or configured producer watch paths change.
 */
public final class WorkspaceWatcher implements AutoCloseable {

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".intellijPlatform", "node_modules", ".venv", "venv", "__pycache__");

    private final WorkspaceIndex index;
    private final WatchService watchService;
    private final @Nullable Runnable onChange;
    private final List<PathMatcher> producerWatchMatchers;
    private final Map<WatchKey, Path> keys = new HashMap<>();
    private final Thread thread;
    private volatile boolean running = true;

    private WorkspaceWatcher(WorkspaceIndex index, WatchService watchService, @Nullable Runnable onChange) {
        this.index = index;
        this.watchService = watchService;
        this.onChange = onChange;
        List<String> patterns = new ArrayList<>();
        for (ProducerConfig producer : index.config().producers()) {
            patterns.addAll(producer.watch());
        }
        this.producerWatchMatchers = WorkspaceIndex.compileGlobs(patterns);
        registerTree(index.config().workspaceRoot());
        this.thread = new Thread(this::watchLoop, "pickleflow-workspace-watcher");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    /**
     * Starts watching the workspace directory tree in a daemon thread.
     *
     * @param index workspace index to mark dirty on relevant file events
     * @return running watcher instance
     * @throws IOException if the OS watch service cannot be created
     */
    public static WorkspaceWatcher start(WorkspaceIndex index) throws IOException {
        return start(index, null);
    }

    /**
     * Starts watching the workspace directory tree in a daemon thread and invokes {@code onChange} after marking the
     * index dirty.
     *
     * @param index    workspace index to mark dirty on relevant file events
     * @param onChange optional callback invoked after relevant changes, or {@code null}
     * @return running watcher instance
     * @throws IOException if the OS watch service cannot be created
     */
    public static WorkspaceWatcher start(WorkspaceIndex index, @Nullable Runnable onChange) throws IOException {
        Objects.requireNonNull(index, "index");
        WatchService watchService = FileSystems.getDefault().newWatchService();
        return new WorkspaceWatcher(index, watchService, onChange);
    }

    @Override
    public void close() throws IOException {
        running = false;
        watchService.close();
        thread.interrupt();
    }

    private void registerTree(Path root) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && IGNORED_DIRS.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    registerSingle(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // Best-effort registration; inaccessible directories are skipped.
        }
    }

    private void registerSingle(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try {
            WatchKey key = dir.register(watchService,
                    StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY,
                    StandardWatchEventKinds.ENTRY_DELETE);
            keys.put(key, dir);
        } catch (IOException ignored) {
            // Best-effort registration.
        }
    }

    private void watchLoop() {
        while (running) {
            WatchKey key;
            try {
                key = watchService.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ClosedWatchServiceException e) {
                return;
            }
            if (key == null) {
                continue;
            }
            Path dir = keys.get(key);
            if (dir != null) {
                boolean relevant = false;
                for (WatchEvent<?> event : key.pollEvents()) {
                    if (Objects.equals(event.kind(), StandardWatchEventKinds.OVERFLOW)) {
                        relevant = true; // marking the index dirty outdates the freshness as well
                        continue;
                    }
                    Object context = event.context();
                    if (context instanceof Path childName) {
                        Path child = dir.resolve(childName);
                        // any file may be one a producer watches, which outdates the vocabulary's freshness
                        index.fileChanged(child);
                        if (Objects.equals(event.kind(), StandardWatchEventKinds.ENTRY_CREATE)
                                && Files.isDirectory(child)
                                && !IGNORED_DIRS.contains(childName.toString())) {
                            registerTree(child);
                            relevant = true;
                        } else if (isRelevantFile(child)) {
                            relevant = true;
                        }
                    }
                }
                if (relevant) {
                    index.markDirty();
                    if (onChange != null) {
                        try {
                            onChange.run();
                        } catch (RuntimeException ignored) {
                            // Never terminate watcher thread on listener failure.
                        }
                    }
                }
            }
            if (!key.reset()) {
                keys.remove(key);
            }
        }
    }

    private boolean isRelevantFile(Path file) {
        String name = file.getFileName().toString();
        if (name.endsWith(".feature") || name.endsWith(".json")) {
            return true;
        }
        return !producerWatchMatchers.isEmpty()
                && WorkspaceIndex.matchesAnyGlob(producerWatchMatchers, index.relativize(file));
    }
}
