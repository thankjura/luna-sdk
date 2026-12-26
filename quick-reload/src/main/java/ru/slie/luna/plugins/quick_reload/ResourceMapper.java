package ru.slie.luna.plugins.quick_reload;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ResourceMapper {
    private final Map<String, Path> replaces = new ConcurrentHashMap<>();

    public ResourceMapper() {
    }

    public void addReplace(String uri, Path fileLocation) {
        replaces.put(normalizeUri(uri), fileLocation);
    }

    public void removeReplace(String uri) {
        replaces.remove(normalizeUri(uri));
    }

    public Map<String, Path> getReplaces() {
        return Collections.unmodifiableMap(replaces);
    }

    private static String normalizeUri(String uri) {
        String normalized = uri.trim();
        while (normalized.endsWith("/") && normalized.length() > 1) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
