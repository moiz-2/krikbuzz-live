package com.krikbuzz.live.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SpaAndCorsConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppProperties appProperties;

    @Test
    void spaResolverServesStaticFilesFallsBackForRoutesAndSkipsApiWsAndMissingFiles(@TempDir Path tempDir) throws Exception {
        Path indexFile = tempDir.resolve("index.html");
        Files.writeString(indexFile, "<html>krikbuzz</html>");
        Path assetDir = tempDir.resolve("assets");
        Files.createDirectories(assetDir);
        Path assetFile = assetDir.resolve("app.js");
        Files.writeString(assetFile, "console.log('ok');");

        Resource location = new FileSystemResource(tempDir.toString() + "/");
        Resource indexResource = new FileSystemResource(indexFile);
        SpaWebConfig.SpaPathResourceResolver resolver = new SpaWebConfig.SpaPathResourceResolver(indexResource);

        assertThat(resolver.getResource("", location)).isSameAs(indexResource);
        assertThat(resolver.getResource("/", location)).isSameAs(indexResource);
        assertThat(resolver.getResource("matches/demo", location)).isSameAs(indexResource);
        assertThat(resolver.getResource("assets/app.js", location)).isNotNull();
        assertThat(resolver.getResource("assets/app.js", location).getFilename()).isEqualTo("app.js");

        assertThat(resolver.getResource("api", location)).isNull();
        assertThat(resolver.getResource("api/matches", location)).isNull();
        assertThat(resolver.getResource("ws", location)).isNull();
        assertThat(resolver.getResource("ws/info", location)).isNull();
        assertThat(resolver.getResource("assets/missing.js", location)).isNull();
        assertThat(resolver.getResource("favicon.ico", location)).isNull();
        assertThat(resolver.getResource(".env", location)).isNull();
    }

    @Test
    void defaultCorsOriginsAllowLocalhostAndRailway() {
        assertThat(appProperties.effectiveCors().effectiveAllowedOrigins())
                .containsExactly(
                        "http://localhost:*",
                        "http://127.0.0.1:*",
                        "https://*.up.railway.app"
                );

        assertThat(new AppProperties.Cors(List.of(" https://example.com/ ", "")).effectiveAllowedOrigins())
                .containsExactly("https://example.com");
        assertThat(new AppProperties.Cors(List.of(" ", "")).effectiveAllowedOrigins())
                .isEqualTo(AppProperties.Cors.DEFAULT_ALLOWED_ORIGINS);
    }

    @Test
    void securityPermitsStaticPwaAndSpaRoutesWhileProtectingApiAndNonGetRoutes() throws Exception {
        // Static/PWA paths and SPA routes are not blocked with 401 (404 when static files aren't packaged in mvn test).
        for (String path : List.of(
                "/",
                "/index.html",
                "/assets/index-abc123.js",
                "/manifest.webmanifest",
                "/sw.js",
                "/registerSW.js",
                "/workbox-abeb32eb.js",
                "/favicon.ico",
                "/pwa-192x192.png",
                "/favicon.svg",
                "/matches/demo",
                "/leaderboard"
        )) {
            mockMvc.perform(get(path))
                    .andExpect(status().isNotFound());
        }

        // Unknown /api routes and non-GET SPA routes remain authenticated (401).
        mockMvc.perform(get("/api/matches/demo/unknown"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/secret.env"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/matches/demo"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void corsAllowsRailwayOriginAndRejectsDisallowedOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://krikbuzz-live.up.railway.app")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://krikbuzz-live.up.railway.app"));

        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://untrusted.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
    }
}
