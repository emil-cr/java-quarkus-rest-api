package org.company.api;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class Sql {
    @FunctionalInterface
    public interface Mapper<T> { T map(ResultSet rs) throws SQLException; }

    @Inject DataSource datasource;

    public <T> List<T> query(String sql, Mapper<T> mapper, Object... parameters) {
        try (var connection = datasource.getConnection(); var statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            try (var rows = statement.executeQuery()) {
                var results = new ArrayList<T>();
                while (rows.next()) {
                    results.add(mapper.map(rows));
                }
                return results;
            }
        } catch (SQLException exception) {
            throw new DatabaseException(exception);
        }
    }

    public int update(String sql, Object... parameters) {
        try (var connection = datasource.getConnection(); var statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            return statement.executeUpdate();
        } catch (SQLException exception) {
            throw new DatabaseException(exception);
        }
    }

    public int insertId(String sql, Object... parameters) {
        return query(sql, rs -> rs.getInt(1), parameters).getFirst();
    }

    public boolean exists(String sql, Object... parameters) {
        return query(sql, rs -> rs.getBoolean(1), parameters).getFirst();
    }

    private void bind(PreparedStatement statement, Object[] parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) {
            statement.setObject(i + 1, parameters[i]);
        }
    }
}
