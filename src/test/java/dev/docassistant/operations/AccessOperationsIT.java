package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import dev.docassistant.fixtures.TestPdfs;
import dev.docassistant.support.ApiCalls;
import dev.docassistant.support.FakeModelGateway;
import dev.docassistant.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The whole access and operations pipeline at the real container database (BR16.1, BR17.3, BR17.6, BR19.1;
 * NFR1.11, NFR6.13, NFR7.14, NFR8.16): the filter order, the request ID on every answer, the closed management
 * paths, the health answer and the dedicated health pool.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "health.cache-ttl=1s")
class AccessOperationsIT extends PostgresIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;

    @Autowired
    FakeModelGateway gateway;

    @Autowired
    DbProbe dbProbe;

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    DataSource dataSource;

    @BeforeEach
    void setUp() {
        gateway.reset();
    }

    @AfterEach
    void restore() {
        gateway.reset();
    }

    @Test
    void aBodyLargerThanTheQuestionLimitWithoutAKeyGets401NotTheBodyLimitAnswer() throws Exception {
        String large = "{\"question\":\"" + "x".repeat(70_000) + "\"}";

        MvcResult withoutKey = mvc.perform(post("/api/v1/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(large))
                .andReturn();
        MvcResult withKey = mvc.perform(post("/api/v1/questions")
                        .header("X-API-Key", API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(large))
                .andReturn();

        assertThat(withoutKey.getResponse().getStatus()).isEqualTo(401);
        assertThat(json(withoutKey).get("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(withKey.getResponse().getStatus()).isEqualTo(400);
        assertThat(json(withKey).get("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(json(withKey).get("requestId").asText())
                .isEqualTo(withKey.getResponse().getHeader("X-Request-Id"));
    }

    @Test
    void theRequestIdHeaderEqualsTheBodyFieldFor401And400And404And500AndIsEchoedOn200() throws Exception {
        // A ready document, so a question reaches the embedding call.
        JsonNode accepted = ApiCalls.upload(mvc, "ids.pdf", TestPdfs.pdf(List.of("Harbour bridge cables page.")));
        ApiCalls.awaitFinalStatus(mvc, accepted.get("id").asText(), Duration.ofSeconds(30));

        MvcResult ok = mvc.perform(
                        get("/api/v1/documents").header("X-API-Key", API_KEY).header("X-Request-Id", "it-200"))
                .andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(ok.getResponse().getHeader("X-Request-Id")).isEqualTo("it-200");

        assertIdsMatch(
                mvc.perform(get("/api/v1/documents").header("X-Request-Id", "it-401"))
                        .andReturn(),
                401,
                "UNAUTHORIZED",
                "it-401");
        assertIdsMatch(
                mvc.perform(post("/api/v1/questions")
                                .header("X-API-Key", API_KEY)
                                .header("X-Request-Id", "it-400")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"question\": "))
                        .andReturn(),
                400,
                "MALFORMED_REQUEST",
                "it-400");
        assertIdsMatch(
                mvc.perform(get("/api/v1/nothing/here")
                                .header("X-API-Key", API_KEY)
                                .header("X-Request-Id", "it-404"))
                        .andReturn(),
                404,
                "NOT_FOUND",
                "it-404");
        gateway.embedQueryWith(text -> {
            throw new IllegalStateException("unexpected IT-MESSAGE-MARKER");
        });
        MvcResult boom = mvc.perform(post("/api/v1/questions")
                        .header("X-API-Key", API_KEY)
                        .header("X-Request-Id", "it-500")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("question", "Harbour bridge cables page"))))
                .andReturn();
        assertIdsMatch(boom, 500, "INTERNAL_ERROR", "it-500");
        assertThat(boom.getResponse().getContentAsString()).doesNotContain("IT-MESSAGE-MARKER");
    }

    @Test
    void theManagementPathsOfNfr714AreUnauthorizedWithoutAKeyAndNotFoundWithOne() throws Exception {
        for (String path : List.of(
                "/actuator", "/actuator/env", "/actuator/info", "/actuator/health/db", "/actuator/health/liveness")) {
            MvcResult without = mvc.perform(get(path)).andReturn();
            MvcResult with = mvc.perform(get(path).header("X-API-Key", API_KEY)).andReturn();

            assertThat(without.getResponse().getStatus()).as(path).isEqualTo(401);
            assertThat(with.getResponse().getStatus()).as(path).isEqualTo(404);
            assertThat(json(with).get("code").asText()).as(path).isEqualTo("NOT_FOUND");
        }
    }

    @Test
    void healthIsUpWithStatusesOnlyAndNeedsNoKey() throws Exception {
        MvcResult result = mvc.perform(get("/actuator/health")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json(result);
        assertThat(body.get("status").asText()).isEqualTo("UP");
        assertThat(body.at("/components/db/status").asText()).isEqualTo("UP");
        assertThat(body.at("/components/lmStudio/status").asText()).isEqualTo("UP");
        assertThat(body.size()).isEqualTo(2);
        assertThat(result.getResponse().getHeader("X-Request-Id")).isNotBlank();
    }

    @Test
    void healthIsDegradedWithAStoppedLmStudioAndRecoversWithoutARestart() throws Exception {
        gateway.reachable(false);
        JsonNode degraded = awaitHealth("DEGRADED");
        assertThat(degraded.at("/components/db/status").asText()).isEqualTo("UP");
        assertThat(degraded.at("/components/lmStudio/status").asText()).isEqualTo("DOWN");
        assertThat(mvc.perform(get("/actuator/health"))
                        .andReturn()
                        .getResponse()
                        .getStatus())
                .isEqualTo(503);

        gateway.reachable(true);
        awaitHealth("UP");
    }

    @Test
    void theMainPoolKeepsItsSizeFlywayAndRepositoriesUseItAndTheHealthPoolHasOneConnection() throws Exception {
        assertThat(context.getBeansOfType(DataSource.class)).hasSize(1);
        HikariDataSource main = unwrap(dataSource);
        assertThat(main.getMaximumPoolSize()).isEqualTo(10);
        assertThat(main.getJdbcUrl()).isEqualTo(postgres().getJdbcUrl());
        assertThat(jdbc.sql("SELECT count(*) FROM flyway_schema_history")
                        .query(Long.class)
                        .single())
                .isGreaterThanOrEqualTo(2L);
        assertThat(jdbc.sql("SELECT count(*) FROM documents").query(Long.class).single())
                .isNotNull();

        mvc.perform(get("/actuator/health")).andReturn();
        assertThat(dbProbe.poolMaximumSize()).isEqualTo(1);
        assertThat(dbProbe.poolConnections()).isLessThanOrEqualTo(1);
    }

    @Test
    void aUnauthorizedRequestMakesNoDatabaseCall() throws Exception {
        clearInvocations(dataSource);

        for (int i = 0; i < 10; i++) {
            assertThat(mvc.perform(get("/api/v1/documents"))
                            .andReturn()
                            .getResponse()
                            .getStatus())
                    .isEqualTo(401);
            assertThat(mvc.perform(get("/api/v1/documents").header("X-API-Key", "wrong"))
                            .andReturn()
                            .getResponse()
                            .getStatus())
                    .isEqualTo(401);
        }

        org.mockito.Mockito.verify(dataSource, org.mockito.Mockito.never()).getConnection();
    }

    private JsonNode awaitHealth(String expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        JsonNode body;
        do {
            body = json(mvc.perform(get("/actuator/health")).andReturn());
            if (expected.equals(body.get("status").asText())) {
                return body;
            }
            Thread.sleep(200);
        } while (System.nanoTime() < deadline);
        assertThat(body.get("status").asText()).isEqualTo(expected);
        return body;
    }

    private static HikariDataSource unwrap(DataSource spy) {
        return (HikariDataSource) spy;
    }

    private static void assertIdsMatch(MvcResult result, int status, String code, String id) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        JsonNode body = json(result);
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(result.getResponse().getHeader("X-Request-Id")).isEqualTo(id);
        assertThat(body.get("requestId").asText()).isEqualTo(id);
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }
}
