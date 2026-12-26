package com.cloudbase.dto;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.model.ProjectStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A project with its services, as the owner sees it. */
public record ProjectResponse(
        String id,
        String ownerId,
        String ownerName,
        String name,
        String description,
        ProjectStatus status,
        List<Map<String, Object>> sharedVariables,
        Instant createdAt,
        List<ServiceResponse> services
) {

    public static ProjectResponse from(ProjectEntity p) {
        return new ProjectResponse(p.getId(), p.getOwnerId(), p.getOwnerName(), p.getName(), p.getDescription(),
                p.getStatus(), p.getSharedVariables(), p.getCreatedAt(),
                p.getServices().stream().map(ServiceResponse::from).toList());
    }
}
