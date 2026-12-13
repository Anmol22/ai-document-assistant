package dev.docassistant.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registers the {@link ApiKeyFilter} on every path ({@code /*}), after the request-ID filter ({@code
 * HIGHEST_PRECEDENCE + 5}) and before the question body-size filter ({@code + 20}). The filter itself decides
 * exemptions from the {@link ExemptionPolicy}'s fixed list, so a path the container routes differently from its
 * raw spelling can never slip past the check (fail closed).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ApiKeyProperties.class)
class SecurityConfiguration {

    static final int API_KEY_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    @Bean
    ExemptionPolicy exemptionPolicy() {
        return ExemptionPolicy.standard();
    }

    @Bean
    FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(ApiKeyProperties properties, ExemptionPolicy exemptions) {
        FilterRegistrationBean<ApiKeyFilter> registration =
                new FilterRegistrationBean<>(new ApiKeyFilter(properties, exemptions));
        registration.addUrlPatterns("/*");
        registration.setOrder(API_KEY_ORDER);
        return registration;
    }
}
