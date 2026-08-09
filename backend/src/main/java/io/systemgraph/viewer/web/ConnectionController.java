package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseSettingsRequest;
import io.systemgraph.viewer.service.DatabaseConnectionService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connections")
public class ConnectionController {
    private final DatabaseConnectionService connectionService;

    public ConnectionController(DatabaseConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    @PostMapping("/test")
    public ResponseEntity<ConnectionTestResult> test(
            @Valid @RequestBody DatabaseSettingsRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(connectionService.test(request.toInput()));
    }
}
