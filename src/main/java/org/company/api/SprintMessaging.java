package org.company.api;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.jboss.logging.Logger;
import io.smallrye.reactive.messaging.MutinyEmitter;
import io.smallrye.reactive.messaging.kafka.Record;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@ApplicationScoped
public class SprintMessaging {
    public record StateChanged(UUID eventId, int sprintId, int projectId, String lastState,
                               String newState, Instant timestamp, String eventType) {}
    private static final Logger LOG = Logger.getLogger(SprintMessaging.class);
    @Inject @Channel("sprint-state-changes") MutinyEmitter<Record<String, String>> emitter;
    @Inject JsonMapper json;

    public void publish(int sprintId, int projectId, String lastState, String newState) {
        var event = new StateChanged(UUID.randomUUID(), sprintId, projectId, lastState, newState,
                Instant.now(), "SprintStateChangedEvent");
        try {
            emitter.send(Record.of(Integer.toString(sprintId), json.writeValueAsString(event)))
                    .subscribeAsCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);
            LOG.infof("Published %s for sprint %d", event.eventType(), sprintId);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOG.error("Sprint publication interrupted", exception);
            throw new ApiException(503, "Sprint event publication was interrupted.");
        } catch (ExecutionException | TimeoutException exception) {
            LOG.error("Sprint event publication failed", exception);
            throw new ApiException(503, "Sprint event publication failed.");
        } catch (JacksonException exception) {
            throw new IllegalStateException("Unable to serialize sprint event", exception);
        }
    }
}
