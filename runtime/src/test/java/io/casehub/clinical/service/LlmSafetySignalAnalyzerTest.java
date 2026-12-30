package io.casehub.clinical.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.clinical.agent.ClinicalAgentSupport;
import io.casehub.clinical.api.spi.SignalAnalysis;
import io.casehub.clinical.api.spi.TrialSafetyContext;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LlmSafetySignalAnalyzerTest {

    private ChatModel chatModel;
    private LlmSafetySignalAnalyzer analyzer;

    @BeforeEach
    void setup() {
        chatModel = mock(ChatModel.class);
        @SuppressWarnings("unchecked") jakarta.enterprise.event.Event<io.casehub.clinical.agent.ModelSelectionEvent> mockModelEvent = mock(jakarta.enterprise.event.Event.class);
        var support = new ClinicalAgentSupport(chatModel, new ObjectMapper(), mock(ClinicalCascadeBroadcaster.class), mock(io.casehub.platform.api.model.ModelRegistry.class), mockModelEvent);
        analyzer = new LlmSafetySignalAnalyzer(support);
    }

    private TrialSafetyContext sampleContext() {
        UUID trialId = UUID.randomUUID();
        var signal = new TrialSafetyContext.DetectedSignalSummary(
                "GRADE_THRESHOLD", List.of("site-1", "site-2", "site-3"),
                "3 of 5 sites show Grade 3+ AE rate above 10%", "GRADE_3", "NAUSEA");
        return new TrialSafetyContext(trialId, "PHASE_II",
                Map.of(), List.of(signal));
    }

    @Test
    void validJsonResponse_parsedToSignalAnalysis() {
        String json = """
                {"signals":[{"signalType":"GRADE_THRESHOLD","severity":"MODERATE","affectedSites":["site-1","site-2"],\
                "narrative":"Elevated nausea rate across sites","recommendedAction":"Continue monitoring"}],\
                "overallAssessment":"Moderate concern — monitoring recommended","additionalPatterns":["Temporal clustering in week 3"]}""";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(300, 150)).build());

        SignalAnalysis result = analyzer.analyze(sampleContext());

        assertNotNull(result);
        assertEquals(1, result.signals().size());
        assertEquals("GRADE_THRESHOLD", result.signals().get(0).signalType());
        assertEquals("MODERATE", result.signals().get(0).severity());
        assertNotNull(result.overallAssessment());
        assertEquals(1, result.additionalPatterns().size());
    }

    @Test
    void malformedJson_returnsFlagForReviewFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("Cannot analyze these signals")).tokenUsage(new TokenUsage(100, 50)).build());

        SignalAnalysis result = analyzer.analyze(sampleContext());

        assertNotNull(result);
        assertTrue(result.overallAssessment().contains("LLM analysis unavailable"));
        assertFalse(result.signals().isEmpty());
    }

    @Test
    void emptyResponse_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("")).tokenUsage(new TokenUsage(0, 0)).build());

        SignalAnalysis result = analyzer.analyze(sampleContext());

        assertNotNull(result);
        assertTrue(result.overallAssessment().contains("LLM analysis unavailable"));
    }

    @Test
    void llmException_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("timeout"));

        SignalAnalysis result = analyzer.analyze(sampleContext());

        assertNotNull(result);
        assertTrue(result.overallAssessment().contains("LLM analysis unavailable"));
    }
}
