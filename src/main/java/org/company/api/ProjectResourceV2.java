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

@Path("/api/v2/projects")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Authenticated
public class ProjectResourceV2 {
    @Inject CatalogService service;

    @GET
    public List<Project> list() { return service.projects(); }
    @GET @Path("/{key}")
    public Project get(@PathParam("key") String key) { return service.project(key); }
    @POST
    public Response create(@NotNull @Valid ProjectCreateV2 request) {
        Project project = service.createProject(request.key(), request.name(), request.description());
        return Response.created(URI.create("/api/v2/projects/" + project.key())).entity(project).build();
    }
    @PUT @Path("/{key}")
    public Project update(@PathParam("key") String key, @NotNull @Valid ProjectUpdateV2 request) {
        return service.updateProject(key, request.name(), request.description());
    }
    @DELETE @Path("/{key}")
    public Response delete(@PathParam("key") String key) {
        service.deleteProject(key);
        return Response.noContent().build();
    }
}
