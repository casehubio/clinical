package io.casehub.clinical.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import jakarta.enterprise.event.Event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClinicalAgentSupportTest {

    private ChatModel chatModel;
    private ClinicalAgentSupport support;

    record TestResponse(String value, int count) {}

    @BeforeEach
    void setup() {
        chatModel = mock(ChatModel.class);
        @SuppressWarnings("unchecked")
        Event<ModelSelectionEvent> mockEvent = mock(Event.class);
        support = new ClinicalAgentSupport(chatModel, new ObjectMapper(), mock(io.casehub.clinical.service.ClinicalCascadeBroadcaster.class), mock(io.casehub.platform.api.model.ModelRegistry.class), mockEvent);
    }

    private static ChatResponse chatResponse(String text, int inputTokens, int outputTokens) {
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(text))
                .tokenUsage(new TokenUsage(inputTokens, outputTokens))
                .build();
    }

    @Test
    void validJsonResponse_parsedCorrectly() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                chatResponse("{\"value\":\"hello\",\"count\":42}", 10, 20));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-1", null);
        var result = support.invoke(request);
        assertFalse(result.fallbackUsed());
        assertEquals("hello", result.response().value());
        assertEquals(42, result.response().count());
        assertNotNull(result.metrics());
        assertEquals(10, result.metrics().inputTokens());
        assertEquals(20, result.metrics().outputTokens());
        assertFalse(result.metrics().isError());
    }

    @Test
    void markdownFencedJson_extractedCorrectly() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                chatResponse("Here is the result:\n```json\n{\"value\":\"hi\",\"count\":1}\n```\n", 5, 10));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-2", null);
        var result = support.invoke(request);
        assertFalse(result.fallbackUsed());
        assertEquals("hi", result.response().value());
    }

    @Test
    void malformedJson_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                chatResponse("not valid json at all", 5, 10));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-3", null);
        var result = support.invoke(request);
        assertTrue(result.fallbackUsed());
        assertEquals("fallback", result.response().value());
    }

    @Test
    void emptyResponse_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("")).build());
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-4", null);
        var result = support.invoke(request);
        assertTrue(result.fallbackUsed());
    }

    @Test
    void exceptionDuringInvocation_returnsFallback() {
        when(chatModel.chat(any(ChatRequest.class))).thenThrow(
                new RuntimeException("connection failed"));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-6", null);
        var result = support.invoke(request);
        assertTrue(result.fallbackUsed());
        assertNotNull(result.failureReason());
    }

    @Test
    void modelPassedToChatRequest() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                chatResponse("{\"value\":\"ok\",\"count\":1}", 5, 10));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "safety", "corr-7", null);
        support.invoke(request);
        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        var messages = captor.getValue().messages();
        assertTrue(messages.stream().anyMatch(m -> m instanceof dev.langchain4j.data.message.SystemMessage sm && sm.text().equals("system")));
        assertTrue(messages.stream().anyMatch(m -> m instanceof dev.langchain4j.data.message.UserMessage um && um.singleText().equals("user")));
    }

    @Test
    void extractJson_plainJson() {
        assertEquals("{\"a\":1}", support.extractJson("{\"a\":1}"));
    }

    @Test
    void extractJson_fencedJson() {
        String input = "Some text\n```json\n{\"a\":1}\n```\nMore text";
        assertEquals("{\"a\":1}", support.extractJson(input));
    }

    @Test
    void extractJson_embeddedInText() {
        String input = "The result is {\"a\":1} and that's it.";
        assertEquals("{\"a\":1}", support.extractJson(input));
    }

    @Test
    void metricsModelSourcedFromConfig() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                chatResponse("{\"value\":\"ok\",\"count\":1}", 5, 10));
        var request = new ClinicalAgentRequest<>("system", "user", TestResponse.class,
                new TestResponse("fallback", 0), "test", "corr-8", null);
        var result = support.invoke(request);
        assertNotNull(result.metrics());
        assertEquals("sonnet", result.metrics().model());
    }
}
