package dev.biribiri.elysium.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;
import org.springframework.web.servlet.resource.VersionResourceResolver;

import java.time.Duration;
import java.util.List;

/**
 * Serves the pages' stylesheet and scripts under names with a hash of their content, which the templates' {@code @{...}}
 * links are rewritten to. Browsers can then keep them for good, and still get new ones as soon as a release changes them.
 */
@Configuration(proxyBeanMethods = false)
class PageFileServing implements WebMvcConfigurer {

    private static final List<String> PATHS = List.of("/css/", "/js/");

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        for (var path : PATHS) {
            registry.addResourceHandler(path + "*")
                    .addResourceLocations("classpath:/static" + path)
                    .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                    .resourceChain(true)
                    .addResolver(new VersionResourceResolver().addContentVersionStrategy("/**"));
        }
    }

    /**
     * What rewrites the links, which Spring Boot only adds itself when its own resource chain is turned on.
     */
    @Bean
    ResourceUrlEncodingFilter resourceUrlEncodingFilter() {
        return new ResourceUrlEncodingFilter();
    }
}
