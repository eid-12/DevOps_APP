package com.cloudbase.dto;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.model.DeploymentStatus;

import java.time.Instant;

/** A deployment as its owner sees it; the generated compose file (host paths, networks) stays on the server. */
public record DeploymentResponse(
        String id,
        String serviceId,
        String projectId,
        DeploymentStatus status,
        String stage,
        String triggeredBy,
        String commitSha,
        String imageTag,
        String image,
        String rollbackOf,
        Instant startedAt,
        Instant finishedAt,
        String logs,
        String errorMessage
) {

    public static DeploymentResponse from(DeploymentEntity d) {
        return new DeploymentResponse(d.getId(), d.getServiceId(), d.getProjectId(), d.getStatus(), d.getStage(),
                d.getTriggeredBy(), d.getCommitSha(), d.getImageTag(), d.getImage(), d.getRollbackOf(), d.getStartedAt(),
                d.getFinishedAt(), d.getLogs(), d.getErrorMessage());
    }
}
