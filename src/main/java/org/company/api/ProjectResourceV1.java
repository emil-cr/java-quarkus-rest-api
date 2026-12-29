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

@Path("/api/v1/projects")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Authenticated
public class ProjectResourceV1 {
    @Inject CatalogService service;

    @GET
    public List<ProjectV1> list() { return service.projects().stream().map(Project::v1).toList(); }
    @GET @Path("/{key}")
    public ProjectV1 get(@PathParam("key") String key) { return service.project(key).v1(); }
    @POST
    public Response create(@NotNull @Valid ProjectCreateV1 request) {
        Project project = service.createProject(request.key(), request.displayName(), request.description());
        return Response.created(URI.create("/api/v1/projects/" + project.key())).entity(project.v1()).build();
    }
    @PUT @Path("/{key}")
    public ProjectV1 update(@PathParam("key") String key, @NotNull @Valid ProjectUpdateV1 request) {
        return service.updateProject(key, request.displayName(), request.description()).v1();
    }
    @DELETE @Path("/{key}")
    public Response delete(@PathParam("key") String key) {
        service.deleteProject(key);
        return Response.noContent().build();
    }
}
