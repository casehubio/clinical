package io.casehub.clinical.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.clinical.agent.ClinicalAgentSupport;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.casehub.worker.api.WorkerOutcome;
import io.casehub.worker.api.WorkerResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LlmSusarCriteriaEvaluatorTest {

    private ChatModel chatModel;
    private LlmSusarCriteriaEvaluator evaluator;

    @BeforeEach
    void setup() {
        chatModel = mock(ChatModel.class);
        @SuppressWarnings("unchecked") jakarta.enterprise.event.Event<io.casehub.clinical.agent.ModelSelectionEvent> mockModelEvent = mock(jakarta.enterprise.event.Event.class);
        var support = new ClinicalAgentSupport(chatModel, new ObjectMapper(), mock(ClinicalCascadeBroadcaster.class), mock(io.casehub.platform.api.model.ModelRegistry.class), mockModelEvent);
        evaluator = new LlmSusarCriteriaEvaluator(support);
    }

    @Test
    void susarRequired_returnsWorkerResultWithPlannedAction() {
        String json = """
                {"susarRequired":true,"causalityAssessment":"probable","expectednessAssessment":"unexpected","reasoning":"temporal relationship, dose-response","confidence":0.85}""";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(200, 100)).build());

        Map<String, Object> context = Map.of("aeId", UUID.randomUUID().toString());
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertNotNull(result);
        assertEquals(true, result.output().get("susarRequired"));
        assertEquals(true, result.output().get("susarAssessmentComplete"));
        assertEquals("probable", result.output().get("causalityAssessment"));
        assertInstanceOf(WorkerOutcome.Success.class, result.outcome());
        assertNotNull(((WorkerOutcome.Success<?>) result.outcome()).plannedAction());
    }

    @Test
    void susarNotRequired_returnsWorkerResultWithoutPlannedAction() {
        String json = """
                {"susarRequired":false,"causalityAssessment":"unrelated","expectednessAssessment":"expected","reasoning":"known side effect","confidence":0.92}""";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(200, 100)).build());

        Map<String, Object> context = Map.of("aeId", UUID.randomUUID().toString());
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertNotNull(result);
        assertEquals(false, result.output().get("susarRequired"));
        assertInstanceOf(WorkerOutcome.Success.class, result.outcome());
        assertNull(((WorkerOutcome.Success<?>) result.outcome()).plannedAction());
    }

    @Test
    void llmFailure_returnsFallbackSusarRequired() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("connection failed"));

        Map<String, Object> context = Map.of("aeId", UUID.randomUUID().toString());
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertNotNull(result);
        assertEquals(true, result.output().get("susarRequired"));
        assertInstanceOf(WorkerOutcome.Success.class, result.outcome());
        assertNotNull(((WorkerOutcome.Success<?>) result.outcome()).plannedAction());
    }

    @Test
    void malformedJson_returnsFallbackSusarRequired() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("I cannot assess this AE properly")).tokenUsage(new TokenUsage(100, 50)).build());

        Map<String, Object> context = Map.of("aeId", UUID.randomUUID().toString());
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertNotNull(result);
        assertEquals(true, result.output().get("susarRequired"));
    }

    @Test
    void missingAeId_returnsFallbackSusarRequired() {
        Map<String, Object> context = Map.of();
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertNotNull(result);
        assertEquals(true, result.output().get("susarRequired"));
    }

    @Test
    void chatException_returnsFallbackSusarRequired() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("model error"));

        Map<String, Object> context = Map.of("aeId", UUID.randomUUID().toString());
        WorkerResult<Map<String, Object>> result = evaluator.apply(context);

        assertEquals(true, result.output().get("susarRequired"));
    }
}
