package org.company.api;

import java.time.Instant;
import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

@Path("/health")
@PermitAll
public class HealthResource {
    public record Health(String status, Instant timestamp, String version) {}
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Health health() { return new Health("healthy", Instant.now(), "1.0.0"); }
}
