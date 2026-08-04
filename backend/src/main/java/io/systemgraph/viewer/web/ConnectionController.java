package io.systemgraph.viewer.web;

import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/connections")
public class ConnectionController {
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody ConnectionTestRequest request) {
        try (Connection connection = DriverManager.getConnection(
                request.jdbcUrl(),
                request.username(),
                request.password()
        )) {
            connection.setReadOnly(true);
            DatabaseMetaData metadata = connection.getMetaData();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("connected", true);
            result.put("product", metadata.getDatabaseProductName());
            result.put("version", metadata.getDatabaseProductVersion());
            result.put("readOnly", connection.isReadOnly());
            if (request.schema() != null && !request.schema().isBlank()) {
                result.put("schema", request.schema());
            }
            return Map.copyOf(result);
        } catch (SQLException exception) {
            throw new IllegalArgumentException("The database connection could not be established.");
        }
    }

    public record ConnectionTestRequest(
            @NotBlank String jdbcUrl,
            String username,
            String password,
            String schema
    ) {
    }
}
