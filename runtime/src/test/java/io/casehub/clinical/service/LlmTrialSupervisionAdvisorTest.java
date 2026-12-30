package io.casehub.clinical.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.clinical.agent.ClinicalAgentSupport;
import io.casehub.clinical.api.spi.SupervisionAssessment;
import io.casehub.clinical.api.spi.TrialSupervisionContext;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LlmTrialSupervisionAdvisorTest {

    private ChatModel chatModel;
    private LlmTrialSupervisionAdvisor advisor;

    @BeforeEach
    void setup() {
        chatModel = mock(ChatModel.class);
        @SuppressWarnings("unchecked") jakarta.enterprise.event.Event<io.casehub.clinical.agent.ModelSelectionEvent> mockModelEvent = mock(jakarta.enterprise.event.Event.class);
        var support = new ClinicalAgentSupport(chatModel, new ObjectMapper(), mock(ClinicalCascadeBroadcaster.class), mock(io.casehub.platform.api.model.ModelRegistry.class), mockModelEvent);
        advisor = new LlmTrialSupervisionAdvisor(support);
    }

    private TrialSupervisionContext sampleContext() {
        return new TrialSupervisionContext(UUID.randomUUID(), "PHASE_II",
                Map.of("trialId", UUID.randomUUID().toString(), "totalSites", 5));
    }

    @Test
    void validJsonResponse_parsedToAssessment() {
        String json = """
                {"overallHealth":"WATCH","findings":[{"findingType":"enrollment_lag","affectedSites":["site-3"],\
                "severity":"MODERATE","narrative":"Site 3 at 40% of target","recommendedAction":"Increase recruitment"}],\
                "summary":"One site lagging enrollment target"}""";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(300, 150)).build());

        SupervisionAssessment result = advisor.assess(sampleContext());

        assertNotNull(result);
        assertEquals("WATCH", result.overallHealth());
        assertEquals(1, result.findings().size());
        assertEquals("enrollment_lag", result.findings().get(0).findingType());
    }

    @Test
    void malformedJson_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("I need more data")).tokenUsage(new TokenUsage(100, 50)).build());

        SupervisionAssessment result = advisor.assess(sampleContext());

        assertNotNull(result);
        assertEquals("REVIEW_REQUIRED", result.overallHealth());
    }

    @Test
    void emptyResponse_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("")).tokenUsage(new TokenUsage(0, 0)).build());

        SupervisionAssessment result = advisor.assess(sampleContext());

        assertNotNull(result);
        assertEquals("REVIEW_REQUIRED", result.overallHealth());
    }

    @Test
    void llmException_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("timeout"));

        SupervisionAssessment result = advisor.assess(sampleContext());

        assertEquals("REVIEW_REQUIRED", result.overallHealth());
    }
}
