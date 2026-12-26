package com.cloudbase.dto;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.model.ProjectStatus;

import java.time.Instant;
import java.util.List;

/** A project with its services, as the owner sees it. */
public record ProjectResponse(
        String id,
        String ownerId,
        String ownerName,
        String name,
        String description,
        ProjectStatus status,
        List<SharedVariableResponse> sharedVariables,
        Instant createdAt,
        List<ServiceResponse> services
) {

    public static ProjectResponse from(ProjectEntity p) {
        return new ProjectResponse(p.getId(), p.getOwnerId(), p.getOwnerName(), p.getName(), p.getDescription(),
                p.getStatus(), sharedVariablesOf(p), p.getCreatedAt(),
                p.getServices().stream().map(ServiceResponse::from).toList());
    }

    private static List<SharedVariableResponse> sharedVariablesOf(ProjectEntity p) {
        return p.getSharedVariables() == null ? List.of()
                : p.getSharedVariables().stream().map(SharedVariableResponse::from).toList();
    }
}
