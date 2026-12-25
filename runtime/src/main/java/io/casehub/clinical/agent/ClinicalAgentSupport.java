package io.casehub.clinical.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@ApplicationScoped
public class ClinicalAgentSupport {

    private static final Logger  LOG           = Logger.getLogger(ClinicalAgentSupport.class);
    private static final Pattern JSON_FENCE    = Pattern.compile("```(?:json)?\\s*\\n(\\{.*?})\\s*\\n```", Pattern.DOTALL);
    private static final String  DEFAULT_MODEL = "sonnet";

    private final dev.langchain4j.model.chat.ChatModel                   chatModel;
    private final ObjectMapper                                           objectMapper;
    private final io.casehub.clinical.service.ClinicalCascadeBroadcaster cascadeBroadcaster;
    private final io.casehub.platform.api.model.ModelRegistry            modelRegistry;
    private final Event<ModelSelectionEvent>                             modelSelectionEvent;

    @Inject
    public ClinicalAgentSupport(dev.langchain4j.model.chat.ChatModel chatModel, ObjectMapper objectMapper,
                                io.casehub.clinical.service.ClinicalCascadeBroadcaster cascadeBroadcaster,
                                io.casehub.platform.api.model.ModelRegistry modelRegistry,
                                Event<ModelSelectionEvent> modelSelectionEvent) {
        this.chatModel           = chatModel;
        this.objectMapper        = objectMapper;
        this.cascadeBroadcaster  = cascadeBroadcaster;
        this.modelRegistry       = modelRegistry;
        this.modelSelectionEvent = modelSelectionEvent;
    }

    public <T> ClinicalAgentResult<T> invoke(ClinicalAgentRequest<T> request) {
        InvocationMetrics metrics = null;
        if (request.cascadeAeId() != null) {
            cascadeBroadcaster.agentReasoning(request.cascadeAeId(), request.configKey());
        }
        try {
            String model = resolveModel(request.configKey());
            fireModelSelectionEvent(request.configKey(), model);

            var messages = new java.util.ArrayList<dev.langchain4j.data.message.ChatMessage>();
            if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
                messages.add(dev.langchain4j.data.message.SystemMessage.from(request.systemPrompt()));
            }
            messages.add(dev.langchain4j.data.message.UserMessage.from(request.userPrompt()));

            long start = System.nanoTime();
            var response = chatModel.chat(
                    dev.langchain4j.model.chat.request.ChatRequest.builder().messages(messages).modelName(model).build());
            long durationMs = (System.nanoTime() - start) / 1_000_000;

            var tokenUsage   = response.tokenUsage();
            int inputTokens  = tokenUsage != null && tokenUsage.inputTokenCount() != null ? tokenUsage.inputTokenCount() : 0;
            int outputTokens = tokenUsage != null && tokenUsage.outputTokenCount() != null ? tokenUsage.outputTokenCount() : 0;
            metrics = new InvocationMetrics(model, inputTokens, outputTokens,
                                            0, 0, 0, null, durationMs, durationMs, null, 1, false);

            String rawText = response.aiMessage().text();
            if (rawText == null || rawText.isBlank()) {
                LOG.warnf("ClinicalAgentSupport[%s]: empty response — using fallback", request.configKey());
                if (request.cascadeAeId() != null) {
                    cascadeBroadcaster.agentResult(request.cascadeAeId(), request.configKey(), false);
                }
                return ClinicalAgentResult.fallback(request.fallbackValue(), "empty response", metrics);
            }

            String json   = extractJson(rawText);
            T      parsed = objectMapper.readValue(json, request.responseClass());
            if (request.cascadeAeId() != null) {
                cascadeBroadcaster.agentResult(request.cascadeAeId(), request.configKey(), true);
            }
            return ClinicalAgentResult.success(parsed, rawText, metrics);

        } catch (Exception e) {
            LOG.errorf(e, "ClinicalAgentSupport[%s]: invocation failed — using fallback", request.configKey());
            if (request.cascadeAeId() != null) {
                cascadeBroadcaster.agentResult(request.cascadeAeId(), request.configKey(), false);
            }
            return ClinicalAgentResult.fallback(request.fallbackValue(), e.getMessage(), metrics);
        }
    }

    String extractJson(String text) {
        Matcher m = JSON_FENCE.matcher(text);
        if (m.find()) {return m.group(1);}
        int start = text.indexOf('{');
        int end   = text.lastIndexOf('}');
        if (start >= 0 && end > start) {return text.substring(start, end + 1);}
        return text;
    }

    private void fireModelSelectionEvent(String configKey, String modelId) {
        try {
            var tier = ClinicalModelTierResolver.resolveTier(configKey,
                                                             org.eclipse.microprofile.config.ConfigProvider.getConfig());
            modelSelectionEvent.fireAsync(new ModelSelectionEvent(configKey, tier, modelId));
        } catch (Exception e) {
            LOG.debugf(e, "Failed to fire ModelSelectionEvent for %s", configKey);
        }
    }

    private String resolveModel(String configKey) {
        try {
            return ClinicalModelTierResolver.resolveModel(configKey,
                                                          org.eclipse.microprofile.config.ConfigProvider.getConfig(), modelRegistry);
        } catch (Exception e) {
            return DEFAULT_MODEL;
        }
    }
}
