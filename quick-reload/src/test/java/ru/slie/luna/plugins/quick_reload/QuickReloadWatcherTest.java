package ru.slie.luna.plugins.quick_reload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class QuickReloadWatcherTest {

    @TempDir
    Path tempDir;

    @Test
    void detectsCreatedJarFile() throws Exception {
        Path watchDir = Files.createDirectories(tempDir.resolve("target"));
        BlockingQueue<Path> events = new LinkedBlockingQueue<>();

        try (QuickReloadWatcher watcher = new QuickReloadWatcher(watchDir, events::add, 50, 50, 50)) {
            assertTrue(watcher.isRunning());
            Thread.sleep(100);

            Path jar = Files.writeString(watchDir.resolve("demo-1.0.0.jar"), "jar-v1");
            Path detected = events.poll(5, TimeUnit.SECONDS);

            assertEquals(jar.toAbsolutePath().normalize(), detected);
        }
    }

    @Test
    void survivesDirectoryDeleteAndRecreate() throws Exception {
        Path watchDir = Files.createDirectories(tempDir.resolve("target"));
        BlockingQueue<Path> events = new LinkedBlockingQueue<>();

        try (QuickReloadWatcher watcher = new QuickReloadWatcher(watchDir, events::add, 50, 50, 50)) {
            Thread.sleep(100);

            Path firstJar = Files.writeString(watchDir.resolve("demo-1.0.0.jar"), "jar-v1");
            assertEquals(firstJar.toAbsolutePath().normalize(), events.poll(5, TimeUnit.SECONDS));

            // Simulate mvn clean package: delete target/ and recreate it with a new jar
            Files.delete(firstJar);
            Files.delete(watchDir);
            Thread.sleep(200);

            assertTrue(watcher.isRunning(), "Watcher must keep running while directory is deleted");

            Files.createDirectories(watchDir);
            Path secondJar = Files.writeString(watchDir.resolve("demo-1.0.1.jar"), "jar-v2");
            Path detected = events.poll(5, TimeUnit.SECONDS);

            assertEquals(secondJar.toAbsolutePath().normalize(), detected);
            assertTrue(watcher.isRunning());
        }
    }
}
