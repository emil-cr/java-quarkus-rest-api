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

@Path("/api/v1/projects/{key}")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Authenticated
public class StoryResource {
    @Inject CatalogService service;

    @GET @Path("/stories")
    public List<Story> list(@PathParam("key") String key) { return service.stories(key); }
    @GET @Path("/sprints/{sprintId}/stories")
    public List<Story> sprintStories(@PathParam("key") String key, @PathParam("sprintId") int sprintId) {
        return service.sprintStories(key, sprintId);
    }
    @GET @Path("/stories/{id}")
    public Story get(@PathParam("key") String key, @PathParam("id") int id) { return service.story(key, id); }
    @POST @Path("/stories")
    public Response create(@PathParam("key") String key, @NotNull @Valid StoryRequest request) {
        Story story = service.createStory(key, request);
        return Response.created(URI.create("/api/v1/projects/" + key + "/stories/" + story.id())).entity(story).build();
    }
    @PUT @Path("/stories/{id}")
    public Story update(@PathParam("key") String key, @PathParam("id") int id, @NotNull @Valid StoryRequest request) {
        return service.updateStory(key, id, request);
    }
    @PATCH @Path("/stories/{id}/status")
    public Story status(@PathParam("key") String key, @PathParam("id") int id, @NotNull @Valid StatusRequest request) {
        return service.changeStatus(key, id, request.status());
    }
    @PATCH @Path("/stories/{id}/sprint")
    public Story assign(@PathParam("key") String key, @PathParam("id") int id, @NotNull @Valid AssignmentRequest request) {
        return service.assignSprint(key, id, request.sprintId());
    }
    @DELETE @Path("/stories/{id}")
    public Response delete(@PathParam("key") String key, @PathParam("id") int id) {
        service.deleteStory(key, id);
        return Response.noContent().build();
    }
}
