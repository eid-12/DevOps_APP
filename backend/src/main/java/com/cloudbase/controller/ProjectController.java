package com.cloudbase.controller;

import com.cloudbase.dto.ProjectDtos.CreateProjectRequest;
import com.cloudbase.dto.ProjectDtos.UpdateProjectRequest;
import com.cloudbase.dto.ProjectDtos.UpsertSharedVariableRequest;
import com.cloudbase.dto.ProjectResponse;
import com.cloudbase.dto.SharedVariableResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.service.project.ProjectService;
import com.cloudbase.service.project.SharedVariableService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Projects and the variables they share with their services. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projects;
    private final SharedVariableService variables;

    public ProjectController(ProjectService projects, SharedVariableService variables) {
        this.projects = projects;
        this.variables = variables;
    }

    @GetMapping
    public List<ProjectResponse> list(@AuthenticationPrincipal UserEntity user) {
        return projects.list(user).stream().map(ProjectResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectResponse create(@AuthenticationPrincipal UserEntity user,
                                  @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                  @Valid @RequestBody CreateProjectRequest request) {
        return ProjectResponse.from(projects.create(user, request, idempotencyKey));
    }

    @GetMapping("/{projectId}")
    public ProjectResponse get(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId) {
        return ProjectResponse.from(projects.get(projectId, user));
    }

    @PutMapping("/{projectId}")
    public ProjectResponse update(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId,
                                  @Valid @RequestBody UpdateProjectRequest request) {
        return ProjectResponse.from(projects.update(projectId, user, request));
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId) {
        projects.delete(projectId, user);
    }

    @GetMapping("/{projectId}/variables")
    public List<SharedVariableResponse> listVariables(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId) {
        return variables.list(projectId, user);
    }

    @PutMapping("/{projectId}/variables")
    public SharedVariableResponse saveVariable(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId,
                                               @Valid @RequestBody UpsertSharedVariableRequest request) {
        return variables.save(projectId, user, request);
    }

    @DeleteMapping("/{projectId}/variables/{variableId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVariable(@AuthenticationPrincipal UserEntity user, @PathVariable String projectId,
                               @PathVariable String variableId) {
        variables.delete(projectId, variableId, user);
    }
}
