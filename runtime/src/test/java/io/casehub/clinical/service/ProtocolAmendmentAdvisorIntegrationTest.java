package io.casehub.clinical.service;

import io.casehub.clinical.api.ClinicalGroups;
import io.casehub.clinical.api.model.CtcaeGrade;
import io.casehub.clinical.api.model.TrialPhase;
import io.casehub.clinical.api.model.TrialStatus;
import io.casehub.clinical.api.spi.AmendmentRecommendation;
import io.casehub.clinical.api.spi.ProtocolAmendmentAdvisor;
import io.casehub.clinical.api.spi.ProtocolAmendmentContext;
import io.casehub.clinical.entity.AdverseEvent;
import io.casehub.clinical.entity.ClinicalTrial;
import io.casehub.clinical.entity.PatientEnrollment;
import io.casehub.clinical.entity.ProtocolAmendment;
import io.casehub.clinical.entity.TrialSite;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.testing.FixedCurrentPrincipal;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusTest
@TestSecurity(user = "test-actor", roles = {ClinicalGroups.SPONSOR, ClinicalGroups.INVESTIGATOR, ClinicalGroups.COORDINATOR})
class ProtocolAmendmentAdvisorIntegrationTest {
    @Inject
    jakarta.persistence.EntityManager em;


    @Inject ProtocolAmendmentAdvisor advisor;
    @Inject FixedCurrentPrincipal principal;
    @InjectMock ChatModel chatModel;

    private UUID trialId;

    @BeforeEach
    @Transactional
    void setUp() {
        em.createQuery("DELETE FROM AdverseEvent").executeUpdate();
        em.createQuery("DELETE FROM ProtocolAmendment").executeUpdate();
        em.createQuery("DELETE FROM PatientEnrollment").executeUpdate();
        em.createQuery("DELETE FROM TrialSite").executeUpdate();
        em.createQuery("DELETE FROM ClinicalTrial").executeUpdate();

        trialId = UUID.randomUUID();
        ClinicalTrial trial = new ClinicalTrial();
        trial.id = trialId;
        trial.protocolId = "AMEND-TEST";
        trial.phase = TrialPhase.PHASE_III;
        trial.sponsor = "TestPharma";
        trial.status = TrialStatus.ACTIVE;
        trial.tenantId = principal.tenancyId();
        em.persist(trial);

        UUID siteId = UUID.randomUUID();
        TrialSite site = new TrialSite();
        site.id = siteId;
        site.trialId = trialId;
        site.investigatorId = "pi-test";
        site.tenantId = principal.tenancyId();
        em.persist(site);

        PatientEnrollment enrollment = new PatientEnrollment();
        enrollment.id = UUID.randomUUID();
        enrollment.siteId = siteId;
        enrollment.patientId = "P001";
        enrollment.tenantId = principal.tenancyId();
        em.persist(enrollment);

        AdverseEvent ae = new AdverseEvent();
        ae.id = UUID.randomUUID();
        ae.enrollmentId = enrollment.id;
        ae.grade = CtcaeGrade.GRADE_4;
        ae.eventType = "Neutropenia";
        ae.unexpected = true;
        ae.suspected = true;
        ae.occurredAt = Instant.now();
        ae.reportedAt = Instant.now();
        ae.tenantId = principal.tenancyId();
        em.persist(ae);

        when(chatModel.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"recommendation\": \"REFER_TO_DSMB\", \"reasoning\": \"Grade 4 AE present\"}")).build());
    }

    @Test
    void cdi_displacement_uses_llm_advisor() {
        assertThat(advisor).isInstanceOf(LlmProtocolAmendmentAdvisor.class);
    }

    @Test
    void advise_with_enriched_context_returns_recommendation() {
        ProtocolAmendmentContext ctx = new ProtocolAmendmentContext(
                UUID.randomUUID(), trialId, "Add imaging endpoint",
                Map.of("trialPhase", "PHASE_III", "totalAdverseEvents", 1L, "grade3PlusCount", 1L, "hasGrade5", false));

        AmendmentRecommendation rec = advisor.advise(ctx);
        assertThat(rec).isEqualTo(AmendmentRecommendation.REFER_TO_DSMB);
    }

    @Test
    void advise_prompt_includes_trial_context() {
        ProtocolAmendmentContext ctx = new ProtocolAmendmentContext(
                UUID.randomUUID(), trialId, "Change primary endpoint",
                Map.of("trialPhase", "PHASE_III", "totalAdverseEvents", 1L, "grade3PlusCount", 1L, "hasGrade5", false, "priorAmendmentCount", 2));

        advisor.advise(ctx);

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture());
        String userPrompt = captor.getValue().messages().stream()
                .filter(m -> m instanceof dev.langchain4j.data.message.UserMessage)
                .map(m -> ((dev.langchain4j.data.message.UserMessage) m).singleText())
                .findFirst().orElse("");
        assertThat(userPrompt).contains("Change primary endpoint");
        assertThat(userPrompt).contains("PHASE_III");
        assertThat(userPrompt).contains("1");
    }
}
