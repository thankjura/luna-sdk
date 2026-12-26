package ru.slie.luna.plugins.quick_reload.rest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;
import ru.slie.luna.plugins.quick_reload.ResourceMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;

@Component
@Order(10)
public class PluginResourceFilter extends OncePerRequestFilter {
    private static final MediaType SVG_MEDIA_TYPE = MediaType.parseMediaType("image/svg+xml");
    private static final String SVG_CSP = "default-src 'none'; sandbox";

    private final ResourceMapper resourceMapper;

    public PluginResourceFilter(ResourceMapper resourceMapper) {
        this.resourceMapper = resourceMapper;
    }

    @Override
    @NullMarked
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String method = request.getMethod();
        boolean isHead = HttpMethod.HEAD.matches(method);
        if (!HttpMethod.GET.matches(method) && !isHead) {
            filterChain.doFilter(request, response);
            return;
        }

        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String pathWithoutContext = (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length())
                : uri;

        for (Map.Entry<String, Path> replace : resourceMapper.getReplaces().entrySet()) {
            String prefix = replace.getKey();
            if (!pathWithoutContext.startsWith(prefix + "/")) {
                continue;
            }

            String rawRelative = pathWithoutContext.substring(prefix.length() + 1);
            String relativePath;
            try {
                relativePath = UriUtils.decode(rawRelative, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }

            Path root = replace.getValue().toAbsolutePath().normalize();
            // Resolve as a path, not as a regex replacement: Windows paths contain backslashes,
            // and ".." must not escape the resources directory
            Path path;
            try {
                path = root.resolve(relativePath).normalize();
            } catch (InvalidPathException e) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            if (!path.startsWith(root)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            if (!Files.isRegularFile(path)) {
                // Fall back to Luna's ResourceRest for resources generated during build / packaged in the JAR
                filterChain.doFilter(request, response);
                return;
            }

            MediaType contentType = MediaTypeFactory.getMediaType(path.getFileName().toString())
                    .orElse(MediaType.APPLICATION_OCTET_STREAM);

            response.setContentType(contentType.toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            if (SVG_MEDIA_TYPE.isCompatibleWith(contentType)) {
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.setHeader("Content-Security-Policy", SVG_CSP);
            }
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentLengthLong(Files.size(path));

            if (!isHead) {
                try (OutputStream out = response.getOutputStream()) {
                    Files.copy(path, out);
                    out.flush();
                }
            }
            return;
        }

        filterChain.doFilter(request, response);
    }
}
