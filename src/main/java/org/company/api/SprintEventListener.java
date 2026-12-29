package org.company.api;

import java.util.UUID;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;
import io.smallrye.reactive.messaging.annotations.Blocking;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@ApplicationScoped
public class SprintEventListener {
    private static final Logger LOG = Logger.getLogger(SprintEventListener.class);
    @Inject Sql db;
    @Inject JsonMapper json;

    @Incoming("sprint-events")
    @Blocking
    @Transactional
    public void receive(String payload) {
        SprintMessaging.StateChanged event;
        try {
            event = json.readValue(payload, SprintMessaging.StateChanged.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Invalid SprintStateChangedEvent JSON", exception);
        }
        boolean activate = "New".equals(event.lastState()) && "Active".equals(event.newState());
        boolean close = "Active".equals(event.lastState()) && "Closed".equals(event.newState());
        if (event.eventId() == null || new UUID(0, 0).equals(event.eventId()) || event.projectId() <= 0
                || event.sprintId() <= 0 || event.timestamp() == null || (!activate && !close)) {
            throw new IllegalArgumentException("Invalid SprintStateChangedEvent");
        }
        int updated = db.update("UPDATE stories SET status = ? WHERE project_id = ? AND sprint_id = ? AND status <> ?",
                activate ? "Ready" : "Closed", event.projectId(), event.sprintId(), activate ? "Ready" : "Closed");
        LOG.infof("Processed sprint %d event; updated %d stories", event.sprintId(), updated);
    }
}
