package dev.docassistant.operations;

import dev.docassistant.gateway.ModelGateway;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Wires the Operations component: the request-ID filter, the health probes and their settings.
 *
 * <p>The three servlet filters run in this order (security-design section 1): the request-ID filter ({@code
 * HIGHEST_PRECEDENCE + 5}, here), the API key filter ({@code + 10}, {@code SecurityConfiguration}), then the
 * question body-size filter ({@code + 20}, {@code AnsweringConfiguration}). A {@code 401} is therefore answered
 * before the body-size limit is checked, and it already carries a request ID.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(HealthProperties.class)
class OperationsConfiguration {

    static final int REQUEST_ID_ORDER = Ordered.HIGHEST_PRECEDENCE + 5;

    @Bean
    FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(REQUEST_ID_ORDER);
        return registration;
    }

    /** The probe owns its one-connection pool; it is not a {@code DataSource} bean (performance-design §3). */
    @Bean(destroyMethod = "close")
    DbProbe dbProbe(DataSourceProperties dataSource, HealthProperties health) {
        return new DbProbe(dataSource, health, new SingleFlightProbe("db", health.probeTimeout(), System::nanoTime));
    }

    @Bean(destroyMethod = "close")
    LmStudioProbe lmStudioProbe(ModelGateway gateway, HealthProperties health) {
        return new LmStudioProbe(
                gateway,
                health,
                new SingleFlightProbe("lmstudio", health.probeTimeout(), System::nanoTime),
                System::nanoTime);
    }

    @Bean
    HealthTransitionLogger healthTransitionLogger() {
        return new HealthTransitionLogger();
    }
}
