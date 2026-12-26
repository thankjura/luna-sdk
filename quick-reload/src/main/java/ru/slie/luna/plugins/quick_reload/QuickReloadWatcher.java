package ru.slie.luna.plugins.quick_reload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class QuickReloadWatcher implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(QuickReloadWatcher.class);
    private static final long DEFAULT_DEBOUNCE_TIME_MS = 1000;
    private static final long DEFAULT_STABILITY_CHECK_MS = 300;
    private static final long DEFAULT_POLL_INTERVAL_MS = 500;
    private static final int MAX_STABILITY_ATTEMPTS = 10;

    private final WatchService watchService;
    private final Thread watcherThread;
    private final Path targetDirectory;
    private final Consumer<Path> onFileChange;
    private final ScheduledExecutorService scheduler;
    private final ConcurrentMap<Path, ScheduledFuture<?>> pendingTasks = new ConcurrentHashMap<>();
    private final long debounceTimeMs;
    private final long stabilityCheckMs;
    private final long pollIntervalMs;
    private volatile boolean closed = false;

    public QuickReloadWatcher(Path targetDirectory, Consumer<Path> onFileChange) throws IOException {
        this(targetDirectory, onFileChange, DEFAULT_DEBOUNCE_TIME_MS, DEFAULT_STABILITY_CHECK_MS, DEFAULT_POLL_INTERVAL_MS);
    }

    QuickReloadWatcher(Path targetDirectory,
                       Consumer<Path> onFileChange,
                       long debounceTimeMs,
                       long stabilityCheckMs,
                       long pollIntervalMs) throws IOException {
        this.targetDirectory = targetDirectory.toAbsolutePath().normalize();
        this.onFileChange = onFileChange;
        this.debounceTimeMs = debounceTimeMs;
        this.stabilityCheckMs = stabilityCheckMs;
        this.pollIntervalMs = pollIntervalMs;
        this.watchService = FileSystems.getDefault().newWatchService();
        this.watcherThread = new Thread(this::watchLoop, "PluginWatcher");
        this.watcherThread.setDaemon(true);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "FileDebounceScheduler");
            t.setDaemon(true);
            return t;
        });
        this.watcherThread.start();
    }

    private boolean isFileStable(Path path) throws IOException, InterruptedException {
        long currentSize = Files.size(path);
        long currentModifiedTime = Files.getLastModifiedTime(path).toMillis();

        Thread.sleep(stabilityCheckMs);

        if (!Files.isRegularFile(path)) {
            return false;
        }

        long nextSize = Files.size(path);
        long nextModifiedTime = Files.getLastModifiedTime(path).toMillis();

        return currentSize == nextSize && currentModifiedTime == nextModifiedTime;
    }

    private boolean isPluginFile(Path jarPath) {
        Path fileName = jarPath.getFileName();
        return fileName != null && fileName.toString().toLowerCase().endsWith(".jar");
    }

    private void onFileModified(Path file) {
        scheduleCheck(file.toAbsolutePath().normalize(), 0, debounceTimeMs);
    }

    private void scheduleCheck(Path file, int attempt, long delayMs) {
        if (closed) {
            return;
        }
        try {
            pendingTasks.compute(file, (f, oldTask) -> {
                if (oldTask != null) {
                    oldTask.cancel(false);
                }
                AtomicReference<ScheduledFuture<?>> futureRef = new AtomicReference<>();
                ScheduledFuture<?> newTask = scheduler.schedule(() -> {
                    boolean rescheduled = false;
                    try {
                        if (closed || !Files.isRegularFile(f)) {
                            return;
                        }
                        if (isFileStable(f)) {
                            onFileChange.accept(f);
                        } else if (!closed && Files.isRegularFile(f)) {
                            if (attempt + 1 < MAX_STABILITY_ATTEMPTS) {
                                rescheduled = true;
                                scheduleCheck(f, attempt + 1, stabilityCheckMs);
                            } else {
                                log.warn("File [{}] did not stabilize after {} attempts, skipping reload", f, MAX_STABILITY_ATTEMPTS);
                            }
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        log.warn("Error processing file changes for [{}]", f, e);
                    } finally {
                        if (!rescheduled) {
                            ScheduledFuture<?> current = futureRef.get();
                            if (current != null) {
                                pendingTasks.remove(f, current);
                            }
                        }
                    }
                }, delayMs, TimeUnit.MILLISECONDS);
                futureRef.set(newTask);
                return newTask;
            });
        } catch (RejectedExecutionException e) {
            if (!closed) {
                log.warn("Could not schedule check for [{}]", file, e);
            }
        }
    }

    private void scanExistingJars() {
        if (!Files.isDirectory(targetDirectory)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(targetDirectory, "*.jar")) {
            for (Path jarPath : stream) {
                if (Files.isRegularFile(jarPath)) {
                    onFileModified(jarPath);
                }
            }
        } catch (IOException e) {
            log.warn("Failed to scan directory [{}] for plugin jars", targetDirectory, e);
        }
    }

    private Object getFileKey(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class).fileKey();
        } catch (IOException e) {
            return null;
        }
    }

    private void watchLoop() {
        boolean scanOnAttach = !Files.isDirectory(targetDirectory);
        while (!closed && !Thread.currentThread().isInterrupted()) {
            WatchKey registeredKey = null;
            try {
                if (!Files.isDirectory(targetDirectory)) {
                    scanOnAttach = true;
                    Thread.sleep(pollIntervalMs);
                    continue;
                }

                Object dirKey = getFileKey(targetDirectory);
                registeredKey = targetDirectory.register(
                        watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY
                );

                if (scanOnAttach) {
                    log.info("Attached watcher to directory [{}], scanning existing jars", targetDirectory);
                    scanExistingJars();
                    scanOnAttach = false;
                }

                while (!closed && !Thread.currentThread().isInterrupted()) {
                    WatchKey key = watchService.poll(pollIntervalMs, TimeUnit.MILLISECONDS);
                    if (key == null) {
                        Object currentKey = getFileKey(targetDirectory);
                        if (!Files.isDirectory(targetDirectory) || (dirKey != null && !dirKey.equals(currentKey))) {
                            log.info("Directory [{}] was removed or replaced, waiting to re-attach", targetDirectory);
                            registeredKey.cancel();
                            scanOnAttach = true;
                            break;
                        }
                        continue;
                    }

                    for (WatchEvent<?> event : key.pollEvents()) {
                        if (event.kind() == StandardWatchEventKinds.OVERFLOW || !(event.context() instanceof Path fileName)) {
                            log.debug("Watch overflow or empty event context in [{}], rescanning jars", targetDirectory);
                            scanExistingJars();
                            continue;
                        }
                        Path jarPath = targetDirectory.resolve(fileName);
                        if (!isPluginFile(jarPath)) {
                            continue;
                        }
                        onFileModified(jarPath);
                    }

                    boolean valid = key.reset();
                    if (!valid) {
                        log.info("Directory [{}] watch key invalidated, waiting to re-attach", targetDirectory);
                        scanOnAttach = true;
                        break;
                    }
                }
            } catch (ClosedWatchServiceException e) {
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (closed) {
                    break;
                }
                log.warn("Error in watch loop for [{}], retrying", targetDirectory, e);
                if (registeredKey != null) {
                    registeredKey.cancel();
                }
                scanOnAttach = true;
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        if (watcherThread != null) {
            watcherThread.interrupt();
        }

        if (watchService != null) {
            watchService.close();
        }

        if (scheduler != null) {
            scheduler.shutdownNow();
        }

        log.debug("File watcher stopped watch [{}]", targetDirectory);
    }

    public boolean isRunning() {
        return !closed && watcherThread != null && watcherThread.isAlive();
    }

    public String getWatchDirectory() {
        return targetDirectory.toString();
    }
}
