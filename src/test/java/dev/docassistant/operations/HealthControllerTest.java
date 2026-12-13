package dev.docassistant.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(OutputCaptureExtension.class)
class HealthControllerTest {

    private final DbProbe db = mock(DbProbe.class);
    private final LmStudioProbe lmStudio = mock(LmStudioProbe.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new HealthController(db, lmStudio, new HealthTransitionLogger()))
            .build();

    @Test
    void bothUpIs200WithStatusesOnly() throws Exception {
        answer(ComponentStatus.UP, ComponentStatus.UP);

        MvcResult result = mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.lmStudio.status").value("UP"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        assertStatusesOnly(result);
    }

    @Test
    void lmStudioDownIs503DegradedAndDatabaseDownIs503Down() throws Exception {
        answer(ComponentStatus.UP, ComponentStatus.DOWN);
        MvcResult degraded = mvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.lmStudio.status").value("DOWN"))
                .andReturn();
        answer(ComponentStatus.DOWN, ComponentStatus.UP);
        MvcResult down = mvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.db.status").value("DOWN"))
                .andExpect(jsonPath("$.components.lmStudio.status").value("UP"))
                .andReturn();

        assertStatusesOnly(degraded);
        assertStatusesOnly(down);
    }

    @Test
    void aProbeThatThrowsWhenStartedStillGivesAFullBodyAndNeverA500(CapturedOutput output) throws Exception {
        when(db.begin()).thenThrow(new IllegalStateException("jdbc:postgresql://secret-host/SECRET-DB"));
        when(lmStudio.begin()).thenThrow(new OutOfMemoryError("SECRET-OOM"));

        MvcResult result = mvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.db.status").value("DOWN"))
                .andExpect(jsonPath("$.components.lmStudio.status").value("DOWN"))
                .andReturn();

        assertStatusesOnly(result);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("SECRET");
        assertThat(output.getAll()).doesNotContain("SECRET");
    }

    @Test
    void aProbeThatThrowsWhileBeingAwaitedStillGivesAFullBody() throws Exception {
        when(db.begin()).thenReturn(() -> {
            throw new IllegalStateException("SECRET-AWAIT");
        });
        when(lmStudio.begin()).thenReturn(() -> null);

        MvcResult result = mvc.perform(get("/actuator/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.components.lmStudio.status").value("DOWN"))
                .andReturn();

        assertStatusesOnly(result);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("SECRET");
    }

    @Test
    void onlyTheExactHealthPathIsMappedAndOnlyForReading() throws Exception {
        answer(ComponentStatus.UP, ComponentStatus.UP);

        mvc.perform(get("/actuator/health/db")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
        mvc.perform(post("/actuator/health")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void aStatusChangeIsLoggedOnceAndASteadyStatusLogsNothingMore(CapturedOutput output) throws Exception {
        answer(ComponentStatus.UP, ComponentStatus.UP);
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/actuator/health"));
        }
        answer(ComponentStatus.UP, ComponentStatus.DOWN);
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/actuator/health"));
        }

        List<String> changes = new ArrayList<>();
        for (String line : output.getAll().split("\\R")) {
            if (line.contains("health.changed")) {
                changes.add(line.substring(line.indexOf("health.changed")).trim());
            }
        }
        assertThat(changes)
                .containsExactly(
                        "health.changed component=db status=UP",
                        "health.changed component=lmStudio status=UP",
                        "health.changed component=lmStudio status=DOWN");
    }

    private void answer(ComponentStatus dbStatus, ComponentStatus lmStatus) {
        when(db.begin()).thenReturn(PendingStatus.of(dbStatus));
        when(lmStudio.begin()).thenReturn(PendingStatus.of(lmStatus));
    }

    private static void assertStatusesOnly(MvcResult result) throws Exception {
        JsonNode body = new ObjectMapper().readTree(result.getResponse().getContentAsString());
        List<String> top = new ArrayList<>();
        body.fieldNames().forEachRemaining(top::add);
        assertThat(top).containsExactlyInAnyOrder("status", "components");
        List<String> components = new ArrayList<>();
        body.get("components").fieldNames().forEachRemaining(components::add);
        assertThat(components).containsExactlyInAnyOrder("db", "lmStudio");
        for (String name : components) {
            List<String> fields = new ArrayList<>();
            body.get("components").get(name).fieldNames().forEachRemaining(fields::add);
            assertThat(fields).containsExactly("status");
        }
    }
}
