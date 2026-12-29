package org.company.api;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public class ApiExceptionMapper implements ExceptionMapper<ApiException> {
    private static final Logger LOG = Logger.getLogger(ApiExceptionMapper.class);
    public record Problem(String type, String title, int status, String detail) {}

    static Response problem(int status, String detail) {
        return Response.status(status).type("application/problem+json")
                .entity(new Problem("about:blank", Response.Status.fromStatusCode(status).getReasonPhrase(), status, detail)).build();
    }

    @Override
    public Response toResponse(ApiException exception) {
        LOG.warnf("API request rejected: %s", exception.getMessage());
        return problem(exception.status(), exception.getMessage());
    }
}
