package io.casehub.clinical.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.clinical.agent.ClinicalAgentSupport;
import io.casehub.clinical.api.model.CriterionResult;
import io.casehub.clinical.entity.ConcomitantMedication;
import io.casehub.clinical.entity.LabResult;
import io.casehub.clinical.entity.PatientEnrollment;
import io.casehub.clinical.entity.VitalSign;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LlmEligibilityCriteriaEvaluatorTest {

    private ChatModel chatModel;
    private LlmEligibilityCriteriaEvaluator evaluator;

    @BeforeEach
    void setup() {
        chatModel = mock(ChatModel.class);
        @SuppressWarnings("unchecked") jakarta.enterprise.event.Event<io.casehub.clinical.agent.ModelSelectionEvent> mockModelEvent = mock(jakarta.enterprise.event.Event.class);
        var support = new ClinicalAgentSupport(chatModel, new ObjectMapper(), mock(ClinicalCascadeBroadcaster.class), mock(io.casehub.platform.api.model.ModelRegistry.class), mockModelEvent);
        evaluator = new LlmEligibilityCriteriaEvaluator(support);
    }

    @Test
    void validJsonResponse_parsedToCriterionResults() {
        String json = """
                {"criteria":[
                    {"criterionId":"criterion-0","met":true,"marginal":false,"reasoning":"Age 45 meets 18-65 range"},
                    {"criterionId":"criterion-1","met":false,"marginal":true,"reasoning":"ECOG 2 borderline for 0-1 requirement"}
                ]}""";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(100, 50)).build());

        List<CriterionResult> results = evaluator.evaluate(
                UUID.randomUUID(), "default",
                List.of("Age 18-65", "ECOG performance status 0-1"));

        assertEquals(2, results.size());
        assertEquals("criterion-0", results.get(0).id());
        assertTrue(results.get(0).met());
        assertFalse(results.get(0).marginal());
        assertEquals("criterion-1", results.get(1).id());
        assertFalse(results.get(1).met());
        assertTrue(results.get(1).marginal());
    }

    @Test
    void malformedJson_returnsAllMarginalFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("I cannot evaluate this patient")).tokenUsage(new TokenUsage(50, 30)).build());

        List<CriterionResult> results = evaluator.evaluate(
                UUID.randomUUID(), "default",
                List.of("Age 18-65", "No prior chemotherapy"));

        assertEquals(2, results.size());
        assertTrue(results.stream().allMatch(CriterionResult::marginal));
        assertTrue(results.stream().noneMatch(CriterionResult::met));
    }

    @Test
    void emptyResponse_returnsAllMarginalFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("")).build());

        List<CriterionResult> results = evaluator.evaluate(
                UUID.randomUUID(), "default",
                List.of("Hemoglobin >= 10 g/dL"));

        assertEquals(1, results.size());
        assertTrue(results.get(0).marginal());
    }

    @Test
    void llmException_returnsAllMarginalFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(
                new RuntimeException("connection timeout"));

        List<CriterionResult> results = evaluator.evaluate(
                UUID.randomUUID(), "default",
                List.of("Age 18-65", "ECOG 0-1", "No active infection"));

        assertEquals(3, results.size());
        assertTrue(results.stream().allMatch(CriterionResult::marginal));
    }

    @Test
    void usesEligibilityConfigKey() {
        String json = "{\"criteria\":[{\"criterionId\":\"c-0\",\"met\":true,\"marginal\":false,\"reasoning\":\"ok\"}]}";
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from(json)).tokenUsage(new TokenUsage(50, 30)).build());

        evaluator.evaluate(UUID.randomUUID(), "default", List.of("Age 18-65"));

        var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        assertNotNull(captor.getValue());
    }
}
