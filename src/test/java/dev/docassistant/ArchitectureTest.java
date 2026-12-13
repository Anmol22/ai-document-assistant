package dev.docassistant;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import dev.docassistant.archfixtures.RogueAsyncUser;
import dev.docassistant.archfixtures.RogueHttpCaller;
import dev.docassistant.archfixtures.RogueModelUser;
import dev.docassistant.archfixtures.RogueUrlOpener;
import dev.docassistant.gateway.ModelGateway;
import dev.docassistant.operations.archfixtures.RogueGatewayInternals;
import java.net.Proxy;
import java.net.URL;
import org.junit.jupiter.api.Test;

/**
 * The confidentiality boundary as build-time rules (BR5.6, NFR2.3, security-design section 1). Only the
 * gateway package may touch model client types or any outbound HTTP client, and package-private
 * implementations stay inside their package (contract C3).
 */
class ArchitectureTest {

    private static final String GATEWAY = "dev.docassistant.gateway..";

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.docassistant");

    static final ArchRule ONLY_GATEWAY_USES_MODEL_CLIENTS = noClasses()
            .that()
            .resideOutsideOfPackage(GATEWAY)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "org.springframework.ai.chat..",
                    "org.springframework.ai.embedding..",
                    "org.springframework.ai.openai..",
                    "com.openai..")
            .because("only the model gateway may call a model (BR5.6)");

    static final ArchRule ONLY_GATEWAY_USES_HTTP_CLIENTS = noClasses()
            .that()
            .resideOutsideOfPackage(GATEWAY)
            .should()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.client.RestClient")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.client.RestTemplate")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("java.net.http.HttpClient")
            .orShould()
            .dependOnClassesThat()
            .resideInAnyPackage("okhttp3..")
            .orShould()
            .callMethod(URL.class, "openConnection")
            .orShould()
            .callMethod(URL.class, "openConnection", Proxy.class)
            .because("no outbound HTTP may leave the service except through the gateway (NFR2.3)");

    /** u4 NFR8.17: the request ID lives on the request thread, so request handling never moves to another one. */
    static final ArchRule NO_ASYNC_REQUEST_HANDLING = noClasses()
            .should()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.scheduling.annotation.Async")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.scheduling.annotation.EnableAsync")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("jakarta.servlet.AsyncContext")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.context.request.async.DeferredResult")
            .because("the request ID is carried by the request thread; an async hand-off would lose it (NFR8.17)");

    /** u4: access control and operations call the gateway only through the {@code ModelGateway} interface. */
    static final ArchRule SECURITY_AND_OPERATIONS_USE_ONLY_THE_GATEWAY_INTERFACE = noClasses()
            .that()
            .resideInAnyPackage("dev.docassistant.security..", "dev.docassistant.operations..")
            .should()
            .dependOnClassesThat(resideInAPackage(GATEWAY)
                    .and(DescribedPredicate.not(
                            com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo(ModelGateway.class))))
            .because("only the ModelGateway interface is the way out to a model (contract C3, NFR2.6)");

    static final ArchRule PACKAGE_PRIVATE_STAYS_IN_ITS_PACKAGE = classes()
            .that()
            .areNotPublic()
            .should(onlyBeAccessedFromTheirOwnPackage())
            .because("component internals are private to their package (contract C3)");

    @Test
    void onlyTheGatewayUsesModelClients() {
        ONLY_GATEWAY_USES_MODEL_CLIENTS.check(PRODUCTION);
    }

    @Test
    void onlyTheGatewayUsesHttpClients() {
        ONLY_GATEWAY_USES_HTTP_CLIENTS.check(PRODUCTION);
    }

    @Test
    void noClassHandlesRequestsOnAnotherThread() {
        NO_ASYNC_REQUEST_HANDLING.check(PRODUCTION);
    }

    @Test
    void securityAndOperationsReachTheGatewayOnlyThroughTheModelGatewayInterface() {
        SECURITY_AND_OPERATIONS_USE_ONLY_THE_GATEWAY_INTERFACE.check(PRODUCTION);
        // Guards against passing vacuously: the operations package really does use ModelGateway.
        assertThat(PRODUCTION.contain("dev.docassistant.operations.LmStudioProbe"))
                .isTrue();
    }

    @Test
    void asyncRuleCatchesAsyncUseAndTheGatewayRuleCatchesAnInternalGatewayClass() {
        JavaClasses asyncRogue = new ClassFileImporter().importClasses(RogueAsyncUser.class);
        JavaClasses gatewayRogue = new ClassFileImporter().importClasses(RogueGatewayInternals.class);

        assertThat(NO_ASYNC_REQUEST_HANDLING.evaluate(asyncRogue).hasViolation())
                .isTrue();
        assertThat(SECURITY_AND_OPERATIONS_USE_ONLY_THE_GATEWAY_INTERFACE
                        .evaluate(gatewayRogue)
                        .hasViolation())
                .isTrue();
        assertThat(PRODUCTION.contain(RogueAsyncUser.class)).isFalse();
    }

    @Test
    void packagePrivateImplementationsAreNotUsedAcrossPackages() {
        PACKAGE_PRIVATE_STAYS_IN_ITS_PACKAGE.check(PRODUCTION);
    }

    @Test
    void theGatewayReallyIsWhereTheModelClientsLive() {
        // Guards against the rules passing vacuously because nothing was imported.
        assertThat(PRODUCTION.contain("dev.docassistant.gateway.LmStudioModelGateway"))
                .isTrue();
        assertThat(PRODUCTION.contain(RogueModelUser.class)).isFalse();
    }

    @Test
    void modelClientRuleCatchesAModelClientOutsideTheGateway() {
        JavaClasses rogue = new ClassFileImporter().importClasses(RogueModelUser.class);

        assertThat(ONLY_GATEWAY_USES_MODEL_CLIENTS.evaluate(rogue).hasViolation())
                .isTrue();
    }

    @Test
    void httpClientRuleCatchesRestClientOutsideTheGateway() {
        JavaClasses rogue = new ClassFileImporter().importClasses(RogueHttpCaller.class);

        assertThat(ONLY_GATEWAY_USES_HTTP_CLIENTS.evaluate(rogue).hasViolation())
                .isTrue();
    }

    @Test
    void httpClientRuleCatchesARawUrlConnectionOutsideTheGateway() {
        JavaClasses rogue = new ClassFileImporter().importClasses(RogueUrlOpener.class);

        assertThat(ONLY_GATEWAY_USES_HTTP_CLIENTS.evaluate(rogue).hasViolation())
                .isTrue();
    }

    private static ArchCondition<JavaClass> onlyBeAccessedFromTheirOwnPackage() {
        return new ArchCondition<>("only be accessed from their own package") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (Dependency dependency : item.getDirectDependenciesToSelf()) {
                    if (!dependency.getOriginClass().getPackageName().equals(item.getPackageName())) {
                        events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                    }
                }
            }
        };
    }
}
