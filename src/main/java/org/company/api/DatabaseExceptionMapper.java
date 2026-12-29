package org.company.api;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public class DatabaseExceptionMapper implements ExceptionMapper<DatabaseException> {
    private static final Logger LOG = Logger.getLogger(DatabaseExceptionMapper.class);
    @Override
    public Response toResponse(DatabaseException exception) {
        String state = exception.sqlException().getSQLState();
        if ("23505".equals(state) || "23503".equals(state)) {
            LOG.warn("Database rejected conflicting change", exception);
            return ApiExceptionMapper.problem(409, "The change conflicts with an existing resource or dependent resource.");
        }
        LOG.error("Database operation failed", exception);
        return ApiExceptionMapper.problem(500, "Database operation failed.");
    }
}
