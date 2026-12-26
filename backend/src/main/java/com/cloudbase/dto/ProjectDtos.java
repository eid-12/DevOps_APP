package com.cloudbase.dto;

import com.cloudbase.model.EnvironmentVariable;
import com.cloudbase.model.ProjectStatus;
import com.cloudbase.model.ResourceQuota;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.VolumeMount;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public final class ProjectDtos {

    private ProjectDtos() {
    }

    /** Upper bounds on tenant-supplied text, so one account cannot store or echo back unbounded payloads. */
    public static final int MAX_HOSTNAME_INPUT = 1000;
    public static final int MAX_NAME = 100;
    public static final int MAX_DESCRIPTION = 2000;
    public static final int MAX_SOURCE_DETAILS = 50;
    public static final int MAX_ENV_VARS = 200;
    public static final int MAX_ENV_VALUE = 32_768;

    public record CreateProjectRequest(
            @NotBlank @Size(max = MAX_NAME) String name,
            @Size(max = MAX_DESCRIPTION) String description
    ) {
    }

    public record CreateServiceRequest(
            @NotBlank @Size(max = MAX_NAME) String name,
            @NotNull ServiceSourceType sourceType,
            @NotNull @Size(max = MAX_SOURCE_DETAILS) Map<String, Object> sourceDetails,
            @Size(max = MAX_ENV_VARS) List<EnvironmentVariable> envVars,
            VolumeMount volume,
            ResourceQuota quota
    ) {
    }

    public record DeployServiceRequest(
            @Size(max = 64) String commitSha,
            @Size(max = 128) String imageTag
    ) {
    }

    public record CreatePreviewRequest(
            @NotBlank @Size(max = 100) String branch
    ) {
    }

    public record UpdateEnvVarsRequest(
            @NotNull @Size(max = MAX_ENV_VARS) List<EnvironmentVariable> envVars
    ) {
    }

    public record SetSubdomainRequest(
            @NotBlank @Size(max = MAX_HOSTNAME_INPUT) String subdomain
    ) {
    }

    /** Bring-your-own hostname (not *.baseDomain). Pass empty string to clear. */
    public record SetCustomDomainRequest(
            @Size(max = MAX_HOSTNAME_INPUT) String domain
    ) {
    }

    public record SetVanitySubdomainRequest(
            @NotBlank @Size(max = MAX_HOSTNAME_INPUT) String slug
    ) {
    }

    /** Account vanity slot status for the Network UI. */
    public record VanityStatusResponse(
            String baseDomain,
            int limitPerAccount,
            String claimedSlug,
            String claimedFqdn,
            String claimedServiceId,
            boolean thisServiceHoldsVanity
    ) {
    }

    /** Pre-save availability check for a custom hostname. */
    public record DomainCheckResponse(
            String domain,
            boolean available,
            String reason
    ) {
    }

    public record ExecRequest(
            @NotBlank @Size(max = 4096) String command
    ) {
    }

    public record UpsertSharedVariableRequest(
            String id,
            @NotBlank @Size(max = 128) String key,
            @Size(max = MAX_ENV_VALUE) String value,
            boolean isSecret,
            @Size(max = 100) List<String> serviceIds
    ) {
    }

    public record UpdateProjectRequest(
            @Size(max = MAX_NAME) String name,
            @Size(max = MAX_DESCRIPTION) String description,
            ProjectStatus status
    ) {
    }

    public record UpdateServiceRequest(
            @Size(max = MAX_NAME) String name,
            @Size(max = MAX_SOURCE_DETAILS) Map<String, Object> sourceDetails,
            @Size(max = 40) String runtime,
            ResourceQuota quota,
            VolumeMount volume,
            Boolean removeVolume
    ) {
    }
}
