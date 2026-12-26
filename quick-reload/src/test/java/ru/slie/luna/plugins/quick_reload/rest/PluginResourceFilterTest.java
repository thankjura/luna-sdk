package ru.slie.luna.plugins.quick_reload.rest;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import ru.slie.luna.plugins.quick_reload.ResourceMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PluginResourceFilterTest {
    private static final String PREFIX = "/rest/resources/ru.slie.luna.demo";

    @TempDir
    Path tempDir;

    private Path resourcesDir;
    private PluginResourceFilter filter;
    private FilterChain filterChain;

    @BeforeEach
    void setUp() throws Exception {
        resourcesDir = tempDir.resolve("src/main/resources");
        Files.createDirectories(resourcesDir.resolve("frontend"));
        ResourceMapper resourceMapper = new ResourceMapper();
        resourceMapper.addReplace(PREFIX + "/", resourcesDir);
        filter = new PluginResourceFilter(resourceMapper);
        filterChain = mock(FilterChain.class);
    }

    @Test
    void nonMatchingUriDelegatesToFilterChain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rest/quickreload");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void postRequestDelegatesToFilterChainEvenUnderMappedPrefix() throws Exception {
        Files.writeString(resourcesDir.resolve("frontend/app.js"), "console.log('hi');");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PREFIX + "/frontend/app.js");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals(0, response.getContentLength());
    }

    @Test
    void servesStaticFilesWithExpectedMimeTypesAndNoStoreHeader() throws Exception {
        Files.writeString(resourcesDir.resolve("frontend/app.js"), "export const x = 1;");
        Files.writeString(resourcesDir.resolve("frontend/mod.mjs"), "export const y = 2;");
        Files.writeString(resourcesDir.resolve("frontend/style.css"), "body { color: red; }");
        Files.writeString(resourcesDir.resolve("frontend/icon.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>");
        Files.write(resourcesDir.resolve("frontend/font.woff2"), new byte[]{1, 2, 3, 4});

        assertServedFile("frontend/app.js", "text/javascript");
        assertServedFile("frontend/mod.mjs", "text/javascript");
        assertServedFile("frontend/style.css", "text/css");
        assertServedFile("frontend/font.woff2", "font/woff2");

        MockHttpServletResponse svgResponse = requestFile("GET", "", "frontend/icon.svg");
        assertEquals(200, svgResponse.getStatus());
        assertEquals("image/svg+xml", svgResponse.getContentType());
        assertEquals("no-store", svgResponse.getHeader(HttpHeaders.CACHE_CONTROL));
        assertEquals("nosniff", svgResponse.getHeader("X-Content-Type-Options"));
        assertEquals("default-src 'none'; sandbox", svgResponse.getHeader("Content-Security-Policy"));
        verifyNoInteractions(filterChain);
    }

    @Test
    void decodesPercentEncodedFilenameAndStripsContextPath() throws Exception {
        Files.writeString(resourcesDir.resolve("frontend/my file.js"), "export const ok = true;");

        MockHttpServletResponse response = requestFile("GET", "/luna", "frontend/my%20file.js");

        assertEquals(200, response.getStatus());
        assertEquals("export const ok = true;", response.getContentAsString(StandardCharsets.UTF_8));
        verifyNoInteractions(filterChain);
    }

    @Test
    void headRequestReturnsHeadersWithoutBody() throws Exception {
        byte[] content = "export const head = true;".getBytes(StandardCharsets.UTF_8);
        Files.write(resourcesDir.resolve("frontend/head.js"), content);

        MockHttpServletResponse response = requestFile("HEAD", "", "frontend/head.js");

        assertEquals(200, response.getStatus());
        assertEquals(content.length, response.getContentLengthLong());
        assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL));
        assertEquals(0, response.getContentAsByteArray().length);
        verifyNoInteractions(filterChain);
    }

    @Test
    void blocksPathTraversalWithNotFoundWithoutCallingChain() throws Exception {
        Files.writeString(tempDir.resolve("secret.txt"), "top-secret");

        MockHttpServletResponse response = requestFile("GET", "", "../../../secret.txt");

        assertEquals(404, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    @Test
    void blocksEncodedPathTraversalWithNotFoundWithoutCallingChain() throws Exception {
        Files.writeString(tempDir.resolve("secret.txt"), "top-secret");

        MockHttpServletResponse response = requestFile("GET", "", "..%2F..%2F..%2Fsecret.txt");

        assertEquals(404, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    @Test
    void missingFileUnderMappedPrefixFallsBackToFilterChain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", PREFIX + "/generated/missing.js");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void invalidPercentEncodingReturnsNotFound() throws Exception {
        MockHttpServletResponse response = requestFile("GET", "", "frontend/%ZZ.js");

        assertEquals(404, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    private void assertServedFile(String relativePath, String expectedMediaType) throws Exception {
        MockHttpServletResponse response = requestFile("GET", "", relativePath);
        assertEquals(200, response.getStatus(), "Status for " + relativePath);
        assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL), "Cache-Control for " + relativePath);
        assertNotNull(response.getContentType(), "Content-Type for " + relativePath);
        assertTrue(MediaType.parseMediaType(expectedMediaType).isCompatibleWith(MediaType.parseMediaType(response.getContentType())),
                "Expected " + expectedMediaType + " for " + relativePath + " but got " + response.getContentType());
        assertNull(response.getHeader("Content-Security-Policy"), "Unexpected CSP for " + relativePath);
    }

    private MockHttpServletResponse requestFile(String method, String contextPath, String relativePath) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, contextPath + PREFIX + "/" + relativePath);
        request.setContextPath(contextPath);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, filterChain);
        return response;
    }
}
