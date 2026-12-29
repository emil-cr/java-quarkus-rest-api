package org.company.api;

import java.net.URI;
import java.util.List;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.company.api.Models.*;
import io.quarkus.security.Authenticated;

@Path("/api/v1/projects/{key}/sprints")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Authenticated
public class SprintResource {
    @Inject CatalogService service;

    @GET
    public List<Sprint> list(@PathParam("key") String key) { return service.sprints(key); }
    @GET @Path("/{id}")
    public Sprint get(@PathParam("key") String key, @PathParam("id") int id) { return service.sprint(key, id); }
    @POST
    public Response create(@PathParam("key") String key, @NotNull @Valid SprintRequest request) {
        Sprint sprint = service.createSprint(key, request);
        return Response.created(URI.create("/api/v1/projects/" + key + "/sprints/" + sprint.id())).entity(sprint).build();
    }
    @PUT @Path("/{id}")
    public Sprint update(@PathParam("key") String key, @PathParam("id") int id, @NotNull @Valid SprintRequest request) {
        return service.updateSprint(key, id, request);
    }
    @PATCH @Path("/{id}/activate")
    public Sprint activate(@PathParam("key") String key, @PathParam("id") int id) {
        return service.changeSprintState(key, id, true);
    }
    @PATCH @Path("/{id}/close")
    public Sprint close(@PathParam("key") String key, @PathParam("id") int id) {
        return service.changeSprintState(key, id, false);
    }
    @DELETE @Path("/{id}")
    public Response delete(@PathParam("key") String key, @PathParam("id") int id) {
        service.deleteSprint(key, id);
        return Response.noContent().build();
    }
}
