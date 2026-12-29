package org.company.api;

import java.sql.SQLException;

public class DatabaseException extends RuntimeException {
    public DatabaseException(SQLException cause) { super("Database operation failed.", cause); }
    public SQLException sqlException() { return (SQLException) getCause(); }
}
