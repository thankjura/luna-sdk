package ru.slie.luna.plugins.quick_reload;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.system.plugin.PluginDescriptor;
import ru.slie.luna.system.plugin.PluginManager;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class QuickReloadInstallerTest {
    private static final String TARGET_KEY = "ru.slie.luna.demo";

    @TempDir
    Path tempDir;

    private PluginManager pluginManager;
    private QuickReloadInstaller installer;

    @BeforeEach
    void setUp() {
        I18nResolver i18n = mock(I18nResolver.class);
        when(i18n.getText(anyString(), any(Object[].class))).thenAnswer(inv -> inv.getArgument(0));
        when(i18n.getText(anyString())).thenAnswer(inv -> inv.getArgument(0));
        pluginManager = mock(PluginManager.class);
        installer = new QuickReloadInstaller(i18n, pluginManager);
    }

    @Test
    void ignoresSourcesOriginalAndOtherPluginJarsAndSelectsHighestVersionWithDeps() throws Exception {
        Path plainOld = Files.writeString(tempDir.resolve("demo-1.0.0.jar"), "old");
        Path sourcesJar = Files.writeString(tempDir.resolve("demo-1.0.0-sources.jar"), "sources");
        Path originalJar = Files.writeString(tempDir.resolve("original-demo-9.9.9.jar"), "original");
        Path otherPluginJar = Files.writeString(tempDir.resolve("other-9.9.9.jar"), "other");
        Path v1Plain = Files.writeString(tempDir.resolve("demo-1.1.0-SNAPSHOT.jar"), "v1");
        Path v1Deps = Files.writeString(tempDir.resolve("demo-1.1.0-SNAPSHOT-jar-with-dependencies.jar"), "v1-deps");

        PluginDescriptor plainOldDesc = descriptor(TARGET_KEY, "1.0.0");
        PluginDescriptor originalDesc = descriptor(TARGET_KEY, "9.9.9");
        PluginDescriptor otherDesc = descriptor("ru.slie.luna.other", "9.9.9");
        PluginDescriptor v1PlainDesc = descriptor(TARGET_KEY, "1.1.0-SNAPSHOT");
        PluginDescriptor v1DepsDesc = descriptor(TARGET_KEY, "1.1.0-SNAPSHOT");

        when(pluginManager.getDescriptor(plainOld)).thenReturn(Optional.of(plainOldDesc));
        when(pluginManager.getDescriptor(sourcesJar)).thenReturn(Optional.empty());
        when(pluginManager.getDescriptor(originalJar)).thenReturn(Optional.of(originalDesc));
        when(pluginManager.getDescriptor(otherPluginJar)).thenReturn(Optional.of(otherDesc));
        when(pluginManager.getDescriptor(v1Plain)).thenReturn(Optional.of(v1PlainDesc));
        when(pluginManager.getDescriptor(v1Deps)).thenReturn(Optional.of(v1DepsDesc));

        Optional<Path> candidate = installer.getCandidate(tempDir, TARGET_KEY);

        assertTrue(candidate.isPresent());
        assertEquals(v1Deps, candidate.get());
        verify(pluginManager, never()).getDescriptor(originalJar);
    }

    @Test
    void installPluginIfValidInstallsOnlyMatchingBestCandidate() throws Exception {
        Path oldJar = Files.writeString(tempDir.resolve("demo-1.0.0.jar"), "old");
        Path latestJar = Files.writeString(tempDir.resolve("demo-1.2.0.jar"), "latest");
        Path sourcesJar = Files.writeString(tempDir.resolve("demo-1.2.0-sources.jar"), "sources");

        PluginDescriptor oldDesc = descriptor(TARGET_KEY, "1.0.0");
        PluginDescriptor latestDesc = descriptor(TARGET_KEY, "1.2.0");

        when(pluginManager.getDescriptor(oldJar)).thenReturn(Optional.of(oldDesc));
        when(pluginManager.getDescriptor(latestJar)).thenReturn(Optional.of(latestDesc));
        when(pluginManager.getDescriptor(sourcesJar)).thenReturn(Optional.empty());

        installer.installPluginIfValid(oldJar, TARGET_KEY);
        verify(pluginManager, never()).installPlugin(any(InputStream.class));

        installer.installPluginIfValid(latestJar, TARGET_KEY);
        verify(pluginManager, times(1)).installPlugin(any(InputStream.class));
    }

    private static PluginDescriptor descriptor(String key, String version) {
        PluginDescriptor descriptor = mock(PluginDescriptor.class);
        when(descriptor.getKey()).thenReturn(key);
        when(descriptor.getVersion()).thenReturn(version);
        return descriptor;
    }
}
