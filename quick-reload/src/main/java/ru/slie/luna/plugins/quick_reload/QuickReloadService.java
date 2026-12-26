package ru.slie.luna.plugins.quick_reload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;
import ru.slie.luna.system.plugin.PluginDescriptor;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

@Component
public class QuickReloadService implements InitializingBean, DisposableBean {
    private static final List<String> DESCRIPTOR_FILES = List.of("luna-plugin.yaml", "luna-plugin.yml");

    private final Logger log = LoggerFactory.getLogger(QuickReloadService.class);
    private volatile QuickReloadWatcher watcher;
    private volatile String watchedPluginKey;
    private final QuickReloadInstaller pluginInstaller;
    private final ResourceMapper resourceMapper;

    public QuickReloadService(QuickReloadInstaller pluginInstaller,
                              ResourceMapper resourceMapper) {
        this.pluginInstaller = pluginInstaller;
        this.resourceMapper = resourceMapper;
    }

    @Override
    public void destroy() throws Exception {
        if (watcher != null) {
            watcher.close();
        }
    }

    public Optional<QuickReloadWatcher> getWatcher() {
        return Optional.ofNullable(watcher);
    }

    @Override
    public void afterPropertiesSet() {
        String pluginDir = System.getProperty("quickreload.dir");
        if (pluginDir == null || pluginDir.trim().isEmpty()) {
            return;
        }

        Path targetPath = Path.of(pluginDir.trim()).toAbsolutePath().normalize();

        if (Files.isDirectory(targetPath)) {
            Optional<String> pluginKey = resolvePluginKey(targetPath);
            if (pluginKey.isPresent()) {
                String key = pluginKey.get();
                watchedPluginKey = key;
                registerStaticResources(targetPath, key);

                Optional<Path> candidate = pluginInstaller.getCandidate(targetPath, key);
                candidate.ifPresent(pluginInstaller::installPlugin);
            } else {
                log.info("No plugin descriptor found yet in {}, waiting for build output", targetPath);
            }
        } else {
            log.info("Plugin dir {} does not exist yet, waiting for it to be created", targetPath);
        }

        log.info("Start watching plugin dir {}", targetPath);

        try {
            watcher = new QuickReloadWatcher(targetPath, pluginPath -> handlePluginChange(targetPath, pluginPath));
        } catch (IOException e) {
            log.error("Failed to start watch directory {}", targetPath, e);
        }
    }

    private void handlePluginChange(Path targetPath, Path pluginPath) {
        String key = watchedPluginKey;
        if (key == null) {
            key = resolvePluginKey(targetPath)
                    .or(() -> pluginInstaller.getDescriptor(pluginPath)
                            .map(PluginDescriptor::getKey)
                            .filter(k -> !k.isBlank()))
                    .orElse(null);
            if (key == null) {
                return;
            }
            watchedPluginKey = key;
            registerStaticResources(targetPath, key);
        }

        pluginInstaller.installPluginIfValid(pluginPath, key);
    }

    private Optional<String> resolvePluginKey(Path targetPath) {
        Path classesDir = targetPath.resolve("classes");
        YAMLMapper mapper = new YAMLMapper();
        for (String fileName : DESCRIPTOR_FILES) {
            Path descriptorPath = classesDir.resolve(fileName);
            if (!Files.isRegularFile(descriptorPath)) {
                continue;
            }
            try {
                PluginDescriptor descriptor = mapper.readValue(descriptorPath, PluginDescriptor.class);
                if (descriptor != null && descriptor.getKey() != null && !descriptor.getKey().isBlank()) {
                    return Optional.of(descriptor.getKey());
                }
                log.warn("Plugin descriptor {} does not declare a valid key", descriptorPath);
            } catch (Exception e) {
                log.warn("Failed to read plugin descriptor {}", descriptorPath, e);
            }
        }

        return pluginInstaller.getCandidate(targetPath, null)
                .flatMap(pluginInstaller::getDescriptor)
                .map(PluginDescriptor::getKey)
                .filter(k -> !k.isBlank());
    }

    private void registerStaticResources(Path targetPath, String pluginKey) {
        Path projectDir = targetPath.getParent();
        if (projectDir == null) {
            log.warn("Cannot determine project directory from {}", targetPath);
            return;
        }
        Path resourcesDir = projectDir.resolve("src").resolve("main").resolve("resources");
        resourceMapper.addReplace("/rest/resources/" + pluginKey, resourcesDir);
        log.info("Mapped static resources /rest/resources/{} -> {}", pluginKey, resourcesDir);
    }
}
