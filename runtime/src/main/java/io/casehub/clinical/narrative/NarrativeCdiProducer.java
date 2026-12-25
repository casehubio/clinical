package io.casehub.clinical.narrative;

import io.casehub.agency.summarisation.EventStreamBus;
import io.casehub.agency.perception.narrative.DecisionNarrativePipeline;
import io.casehub.agency.perception.narrative.DecisionSignal;
import dev.langchain4j.model.chat.ChatModel;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class NarrativeCdiProducer {

    @Produces
    @ApplicationScoped
    DecisionNarrativePipeline pipeline(ChatModel chatModel) {
        return new DecisionNarrativePipeline(chatModel);
    }

    @Produces
    @ApplicationScoped
    EventStreamBus<DecisionSignal> signalBus(DecisionNarrativePipeline pipeline) {
        return pipeline.signalBus();
    }
}
