package com.cloudbase.dto;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;

import java.time.Instant;
import java.util.Map;

/** A service as its owner sees it. Ids of the platform's own infrastructure stay out. */
public record ServiceResponse(
        String id,
        String projectId,
        String name,
        ServiceSourceType sourceType,
        Map<String, Object> sourceDetails,
        ServiceStatus status,
        String setupState,
        boolean quarantined,
        String subdomain,
        String customDomain,
        Instant customDomainVerifiedAt,
        String customDomainPending,
        String customDomainToken,
        Instant customDomainRequestedAt,
        String containerName,
        Integer containerPort,
        boolean envPendingDeploy,
        Map<String, Object> envVars,
        String volumeMountPath,
        Integer volumeSizeGb,
        int quotaMemoryMb,
        int quotaCpuMilli,
        int quotaStorageGb,
        String latestDeploymentId,
        Instant createdAt,
        String previewOf
) {

    public static ServiceResponse from(ServiceEntity s) {
        return new ServiceResponse(
                s.getId(), s.getProjectId(), s.getName(), s.getSourceType(), s.getSourceDetails(), s.getStatus(),
                s.getSetupState(), s.isQuarantined(), s.getSubdomain(), s.getCustomDomain(),
                s.getCustomDomainVerifiedAt(), s.getCustomDomainPending(), s.getCustomDomainToken(),
                s.getCustomDomainRequestedAt(), s.getContainerName(), s.getContainerPort(), s.isEnvPendingDeploy(),
                s.getEnvVars(), s.getVolumeMountPath(), s.getVolumeSizeGb(), s.getQuotaMemoryMb(),
                s.getQuotaCpuMilli(), s.getQuotaStorageGb(), s.getLatestDeploymentId(), s.getCreatedAt(), s.getPreviewOf());
    }
}
