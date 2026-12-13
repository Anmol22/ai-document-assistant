package dev.docassistant.answering;

import dev.docassistant.documents.DocumentLibrary;
import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.index.KnowledgeIndex;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AnsweringProperties.class)
class AnsweringConfiguration {

    /** Runs after the API key check (which is {@code HIGHEST_PRECEDENCE + 10}), before Spring MVC. */
    static final int BODY_LIMIT_ORDER = Ordered.HIGHEST_PRECEDENCE + 20;

    @Bean
    QuestionAnswering questionAnswering(
            AnsweringProperties properties, ModelGateway gateway, KnowledgeIndex index, DocumentLibrary library) {
        return new QuestionAnswering(
                gateway,
                index,
                library,
                new PromptBuilder(),
                new CitationAssembler(properties.excerptLength()),
                properties);
    }

    /** The 64 KB question body cap (NFR7.4), on the question endpoint only. */
    @Bean
    FilterRegistrationBean<QuestionBodyLimitFilter> questionBodyLimitFilter() {
        FilterRegistrationBean<QuestionBodyLimitFilter> registration =
                new FilterRegistrationBean<>(new QuestionBodyLimitFilter());
        registration.addUrlPatterns("/api/v1/questions");
        registration.setOrder(BODY_LIMIT_ORDER);
        return registration;
    }
}
