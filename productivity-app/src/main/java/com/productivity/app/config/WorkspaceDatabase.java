package com.productivity.app.config;

import com.productivity.core.security.Workspace;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DelegatingDataSource;

@Configuration
public class WorkspaceDatabase {
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource workspacePool(DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    @Bean
    @Primary
    DataSource dataSource(HikariDataSource pool) throws SQLException {
        String original;
        try (Connection connection = pool.getConnection()) {
            original = connection.getSchema();
        }
        return new DelegatingDataSource(pool) {
            private Connection select(Connection connection) throws SQLException {
                try {
                    var id = Workspace.current();
                    connection.setSchema(id == null ? original : Workspace.schema(id));
                    return connection;
                } catch (SQLException ex) {
                    connection.close();
                    throw ex;
                }
            }

            @Override public Connection getConnection() throws SQLException {
                return select(super.getConnection());
            }
            @Override public Connection getConnection(String user, String password) throws SQLException {
                return select(super.getConnection(user, password));
            }
        };
    }
}
