package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.service.DatabaseConnectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ConnectionControllerTest {
    private DatabaseConnectionService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(DatabaseConnectionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ConnectionController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void testsAValidatedDatabaseRequestWithoutCachingTheResult() throws Exception {
        DatabaseInput input = new DatabaseInput(
                "jdbc:mariadb://127.0.0.1:3306/orders",
                "application",
                "secret",
                "sales"
        );
        when(service.test(input)).thenReturn(new ConnectionTestResult(
                true,
                "org.mariadb.jdbc.Driver",
                "MariaDB",
                "11.4",
                true,
                "sales",
                12
        ));

        mvc.perform(post("/api/connections/test")
                        .contentType("application/json")
                        .content("""
                                {
                                  "jdbcUrl": "jdbc:mariadb://127.0.0.1:3306/orders",
                                  "username": "application",
                                  "password": "secret",
                                  "schema": "sales"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.product").value("MariaDB"))
                .andExpect(jsonPath("$.readOnly").value(true))
                .andExpect(jsonPath("$.schema").value("sales"))
                .andExpect(jsonPath("$.latencyMillis").value(12));

        verify(service).test(input);
    }

    @Test
    void rejectsAMissingJdbcUrlBeforeCallingTheService() throws Exception {
        mvc.perform(post("/api/connections/test")
                        .contentType("application/json")
                        .content("{\"jdbcUrl\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(service);
    }
}
