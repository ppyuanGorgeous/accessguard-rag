package com.accessguard.ingestion.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Permissive, allow-all CORS so the local demo frontend (a static
 * HTML/JS page, opened directly in a browser - no build tooling, no
 * dev server of its own) can call this API cross-origin. Deliberately
 * open for local/demo use only - a real deployment would restrict this
 * to the actual frontend's origin.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*");
    }
}
