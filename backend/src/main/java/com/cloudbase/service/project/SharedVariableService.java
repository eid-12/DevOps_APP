package com.cloudbase.service.project;

import com.cloudbase.dto.ProjectDtos;
import com.cloudbase.dto.ProjectDtos.UpsertSharedVariableRequest;
import com.cloudbase.dto.SharedVariableResponse;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.service.support.AccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Variables a project shares with the services it picks. Stored as one list on the project, so every change runs
 * under the owner lock: two edits at once must not drop one another. Services pick changes up at their next deploy.
 */
@Service
@Transactional
public class SharedVariableService {

    private final AccessGuard access;

    public SharedVariableService(AccessGuard access) {
        this.access = access;
    }

    @Transactional(readOnly = true)
    public List<SharedVariableResponse> list(String projectId, UserEntity user) {
        return variablesOf(access.project(projectId, user)).stream().map(SharedVariableResponse::from).toList();
    }

    public SharedVariableResponse save(String projectId, UserEntity user, UpsertSharedVariableRequest request) {
        ProjectEntity project = lockedForChange(projectId, user);
        List<Map<String, Object>> variables = variablesOf(project);
        String key = request.key().trim();
        if (!key.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid variable key");
        }
        boolean isNew = request.id() == null || request.id().isBlank();
        int index = isNew ? -1 : indexOf(variables, request.id());
        for (int i = 0; i < variables.size(); i++) {
            if (i != index && key.equals(String.valueOf(variables.get(i).get("key")))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Variable key already exists");
            }
        }
        if (isNew && variables.size() >= ProjectDtos.MAX_ENV_VARS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A project can hold at most " + ProjectDtos.MAX_ENV_VARS + " shared variables");
        }

        Map<String, Object> variable = new LinkedHashMap<>(isNew ? Map.of() : variables.get(index));
        variable.putIfAbsent("id", "svar-" + UUID.randomUUID().toString().substring(0, 8));
        variable.put("key", key);
        variable.put("value", request.value() == null ? "" : request.value());
        variable.put("isSecret", request.isSecret());
        variable.put("serviceIds", ownServices(project, request.serviceIds()));
        variable.put("updatedAt", Instant.now().toString());
        if (isNew) {
            variables.add(0, variable);
        } else {
            variables.set(index, variable);
        }
        project.setSharedVariables(variables);
        return SharedVariableResponse.from(variable);
    }

    public void delete(String projectId, String variableId, UserEntity user) {
        ProjectEntity project = lockedForChange(projectId, user);
        List<Map<String, Object>> variables = variablesOf(project);
        variables.remove(indexOf(variables, variableId));
        project.setSharedVariables(variables);
    }

    private ProjectEntity lockedForChange(String projectId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.project(projectId, user);
        return access.lockedProject(projectId);
    }

    /** A copy: Hibernate only notices a changed JSON column when it is a different object. */
    private static List<Map<String, Object>> variablesOf(ProjectEntity project) {
        return project.getSharedVariables() == null ? new ArrayList<>() : new ArrayList<>(project.getSharedVariables());
    }

    private static int indexOf(List<Map<String, Object>> variables, String id) {
        return IntStream.range(0, variables.size())
                .filter(i -> id.equals(String.valueOf(variables.get(i).get("id"))))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Variable not found"));
    }

    /** Ids of other projects' services would never apply, so they are not stored. */
    private static List<String> ownServices(ProjectEntity project, List<String> requested) {
        List<String> own = project.getServices().stream().map(ServiceEntity::getId).toList();
        return requested == null ? List.of() : requested.stream().filter(own::contains).distinct().toList();
    }
}
