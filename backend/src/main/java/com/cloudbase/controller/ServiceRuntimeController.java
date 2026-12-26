package com.cloudbase.controller;

import com.cloudbase.dto.ProjectDtos.ExecRequest;
import com.cloudbase.dto.RuntimeDtos.DatabaseConnection;
import com.cloudbase.dto.RuntimeDtos.ExecResponse;
import com.cloudbase.dto.RuntimeDtos.LogLine;
import com.cloudbase.dto.RuntimeDtos.MetricsResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.security.TerminalRateLimiter;
import com.cloudbase.service.app.DatabaseConnectionService;
import com.cloudbase.service.app.ServiceRuntimeService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** What happens inside a running service: logs, terminal, metrics and how to connect to a database. */
@RestController
@RequestMapping("/api/projects/services/{serviceId}")
public class ServiceRuntimeController {

    private final ServiceRuntimeService runtime;
    private final DatabaseConnectionService databases;
    private final TerminalRateLimiter rateLimiter;

    public ServiceRuntimeController(ServiceRuntimeService runtime, DatabaseConnectionService databases,
                                    TerminalRateLimiter rateLimiter) {
        this.runtime = runtime;
        this.databases = databases;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/logs")
    public List<LogLine> logs(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                              @RequestParam(defaultValue = "200") int tail) {
        return runtime.logs(serviceId, user, tail);
    }

    @PostMapping("/exec")
    public ExecResponse exec(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                             @Valid @RequestBody ExecRequest request) {
        rateLimiter.acquire(user.getId());
        return new ExecResponse(runtime.exec(serviceId, user, request.command()));
    }

    @GetMapping("/metrics")
    public MetricsResponse metrics(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                   @RequestParam(defaultValue = "1h") String range) {
        return runtime.metrics(serviceId, user, range);
    }

    @GetMapping("/db-connection")
    public DatabaseConnection dbConnection(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return databases.connectionOf(serviceId, user);
    }
}
