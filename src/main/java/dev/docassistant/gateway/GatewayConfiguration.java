package dev.docassistant.gateway;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Validates the model endpoints, then builds the one and only {@link ModelGateway}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ModelGatewayProperties.class)
class GatewayConfiguration {

    @Bean
    ModelGateway modelGateway(ModelGatewayProperties properties) {
        ModelEndpointGuard.Endpoints endpoints = ModelEndpointGuard.check(properties);
        return new LmStudioModelGateway(properties, endpoints);
    }
}
