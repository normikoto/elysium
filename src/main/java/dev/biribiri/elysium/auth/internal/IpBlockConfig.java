package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.moderation.IpBlocks;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs {@link IpBlockFilter} ahead of Spring Security's filters and those that {@code api} puts before them, so that a
 * blocked client's request is refused before any of it is read.
 */
@Configuration(proxyBeanMethods = false)
class IpBlockConfig {

    @Bean
    FilterRegistrationBean<IpBlockFilter> ipBlockFilter(IpBlocks blocks) {
        var registration = new FilterRegistrationBean<>(new IpBlockFilter(blocks));
        registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 30);
        return registration;
    }
}
