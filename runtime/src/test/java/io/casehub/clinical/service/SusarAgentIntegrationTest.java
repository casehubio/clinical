package io.casehub.clinical.service;

import io.casehub.clinical.api.ClinicalGroups;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.testing.FixedCurrentPrincipal;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@QuarkusTest
@TestSecurity(user = "test-actor", roles = {ClinicalGroups.SPONSOR, ClinicalGroups.INVESTIGATOR, ClinicalGroups.COORDINATOR})
class SusarAgentIntegrationTest {

    @Inject SusarEvaluatorFunction evaluatorFunction;
    @Inject FixedCurrentPrincipal principal;
    @InjectMock ChatModel chatModel;

    @BeforeEach
    void setup() {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"susarRequired\":true,\"causalityAssessment\":\"probable\",\"expectednessAssessment\":\"unexpected\",\"reasoning\":\"test\",\"confidence\":0.9}")).build());
    }

    @Test
    void cdiDisplacement_llmImplIsActive() {
        assertInstanceOf(LlmSusarCriteriaEvaluator.class, evaluatorFunction);
    }
}
