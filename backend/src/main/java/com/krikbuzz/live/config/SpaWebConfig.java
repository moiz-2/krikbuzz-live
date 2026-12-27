package com.krikbuzz.live.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;

@Configuration
public class SpaWebConfig implements WebMvcConfigurer {

    private static final Resource INDEX_HTML = new ClassPathResource("/static/index.html");

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .resourceChain(true)
                .addResolver(new SpaPathResourceResolver());
    }

    static final class SpaPathResourceResolver extends PathResourceResolver {

        private final Resource fallbackIndex;

        SpaPathResourceResolver() {
            this(INDEX_HTML);
        }

        SpaPathResourceResolver(Resource fallbackIndex) {
            this.fallbackIndex = fallbackIndex;
        }

        @Override
        protected Resource getResource(String resourcePath, Resource location) throws IOException {
            String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;

            if (normalized.equals("api")
                    || normalized.startsWith("api/")
                    || normalized.equals("ws")
                    || normalized.startsWith("ws/")) {
                return null;
            }

            if (normalized.isEmpty()) {
                return resolveFallbackIndex();
            }

            Resource requestedResource = super.getResource(normalized, location);
            if (requestedResource != null) {
                return requestedResource;
            }

            if (hasFileExtensionOrDotSegment(normalized)) {
                return null;
            }

            return resolveFallbackIndex();
        }

        private Resource resolveFallbackIndex() {
            return fallbackIndex.exists() && fallbackIndex.isReadable() ? fallbackIndex : null;
        }

        static boolean hasFileExtensionOrDotSegment(String path) {
            int lastSlash = path.lastIndexOf('/');
            String lastSegment = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
            return lastSegment.contains(".");
        }
    }
}
