package dev.docassistant.operations;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The API description that Swagger UI renders (BR16.5, BR16.6, NFR7.13, security-design section 5).
 *
 * <ul>
 *   <li>One security scheme, the {@code X-API-Key} header, applied to every operation under {@code /api/v1}, so
 *       Swagger UI sends the key the user typed and a call made from it is checked like any other.
 *   <li>The health operation needs no key: its security list is empty.
 *   <li>One relative {@code servers} entry ({@code /}), so the description names no host.
 *   <li>Swagger UI does not remember the key ({@code springdoc.swagger-ui.persist-authorization=false} in
 *       {@code application.yml}).
 * </ul>
 *
 * The description is generated from the controllers' signatures only, so it holds no document, chunk or question
 * text and no configuration value.
 */
@Configuration(proxyBeanMethods = false)
class ApiDocsConfiguration {

    static final String SCHEME = "ApiKey";
    static final String HEADER = "X-API-Key";
    static final String API_PREFIX = "/api/v1";

    @Bean
    GlobalOpenApiCustomizer apiKeyScheme() {
        return ApiDocsConfiguration::customise;
    }

    static void customise(OpenAPI openApi) {
        if (openApi.getInfo() == null) {
            openApi.setInfo(new Info());
        }
        openApi.getInfo().setTitle("AI Document Assistant API");
        openApi.setServers(List.of(new Server().url("/")));

        Components components = openApi.getComponents() == null ? new Components() : openApi.getComponents();
        components.addSecuritySchemes(
                SCHEME,
                new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name(HEADER)
                        .description("The shared API key. Required on every /api/v1 call."));
        openApi.setComponents(components);

        if (openApi.getPaths() == null) {
            return;
        }
        for (Map.Entry<String, PathItem> path : openApi.getPaths().entrySet()) {
            if (path.getKey().startsWith(API_PREFIX + "/")) {
                path.getValue()
                        .readOperations()
                        .forEach(
                                operation -> operation.setSecurity(List.of(new SecurityRequirement().addList(SCHEME))));
            } else if (path.getKey().equals("/actuator/health")) {
                path.getValue().readOperations().forEach(ApiDocsConfiguration::needsNoKey);
            }
        }
    }

    private static void needsNoKey(Operation operation) {
        operation.setSecurity(List.of());
    }
}
