package ru.slie.luna.plugins.quick_reload;

import org.apache.maven.artifact.versioning.ComparableVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.plugins.quick_reload.models.PluginFile;
import ru.slie.luna.system.plugin.PluginDescriptor;
import ru.slie.luna.system.plugin.PluginManager;
import ru.slie.luna.system.plugin.PluginUpdateInProgressException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class QuickReloadInstaller {
    private static final Logger log = LoggerFactory.getLogger(QuickReloadInstaller.class);
    private static final Pattern JAR_PATTERN = Pattern.compile("^(?<name>.*?)-(?<version>\\d+(?:\\.\\d+.*?)*)(?<deps>-jar-with-dependencies)?\\.jar$");

    private final I18nResolver i18n;
    private final PluginManager pluginManager;

    public QuickReloadInstaller(I18nResolver i18n,
                                PluginManager pluginManager) {
        this.i18n = i18n;
        this.pluginManager = pluginManager;
    }

    public Optional<PluginDescriptor> getDescriptor(Path pluginPath) {
        try {
            return pluginManager.getDescriptor(pluginPath);
        } catch (Exception e) {
            log.warn(i18n.getText("quickreload.service.failed_read_file", pluginPath.toString()), e);
        }

        return Optional.empty();
    }

    public void installPlugin(Path pluginJar) {
        if (!Files.isRegularFile(pluginJar)) {
            return;
        }
        try (InputStream inputStream = Files.newInputStream(pluginJar)) {
            pluginManager.installPlugin(inputStream);
        } catch (PluginUpdateInProgressException e) {
            log.warn("Plugin update already in progress for {}", pluginJar, e);
        } catch (Exception e) {
            log.error(i18n.getText("quickreload.service.failed_read_file", pluginJar.toString()), e);
        }
    }

    public void installPluginIfValid(Path pluginPath, String pluginKey) {
        Optional<PluginDescriptor> descriptor = getDescriptor(pluginPath);
        if (descriptor.isEmpty() || !pluginKey.equals(descriptor.get().getKey())) {
            return;
        }

        Optional<Path> candidate = getCandidate(pluginPath.getParent(), pluginKey);
        if (candidate.isPresent()
                && candidate.get().toAbsolutePath().normalize().equals(pluginPath.toAbsolutePath().normalize())) {
            installPlugin(pluginPath);
        }
    }

    public Optional<Path> getCandidate(Path targetDirectory) {
        return getCandidate(targetDirectory, null);
    }

    public Optional<Path> getCandidate(Path targetDirectory, String expectedPluginKey) {
        if (targetDirectory == null || !Files.isDirectory(targetDirectory)) {
            return Optional.empty();
        }

        List<PluginFile> plugins = new ArrayList<>();
        log.info(i18n.getText("quickreload.service.start_scan_dir", targetDirectory.toString()));

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(targetDirectory, "*.jar")) {
            for (Path path : stream) {
                if (!Files.isRegularFile(path)) {
                    continue;
                }
                String fileName = path.getFileName().toString();
                if (fileName.startsWith("original-")) {
                    continue;
                }

                Optional<PluginDescriptor> descriptorOpt = getDescriptor(path);
                if (descriptorOpt.isEmpty()) {
                    continue;
                }
                PluginDescriptor descriptor = descriptorOpt.get();
                if (expectedPluginKey != null && !expectedPluginKey.equals(descriptor.getKey())) {
                    continue;
                }

                Matcher matcher = JAR_PATTERN.matcher(fileName);
                String pluginName;
                String version;
                boolean withDeps;
                if (matcher.matches()) {
                    pluginName = matcher.group("name");
                    version = matcher.group("version");
                    withDeps = matcher.group("deps") != null;
                } else {
                    pluginName = descriptor.getKey();
                    version = descriptor.getVersion() != null ? descriptor.getVersion() : "0";
                    withDeps = fileName.endsWith("-jar-with-dependencies.jar");
                }
                plugins.add(new PluginFile(pluginName, new ComparableVersion(version), withDeps, path));
            }
        } catch (IOException e) {
            log.error(i18n.getText("quickreload.service.failed_scan_dir", targetDirectory.toString()), e);
            return Optional.empty();
        }

        if (plugins.isEmpty()) {
            return Optional.empty();
        }

        Collections.sort(plugins);
        Path pluginPath = plugins.getLast().path();
        log.info(i18n.getText("quickreload.service.fonded_file", pluginPath.toString()));
        return Optional.of(pluginPath);
    }
}
