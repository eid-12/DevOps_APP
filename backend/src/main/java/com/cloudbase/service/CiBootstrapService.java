package com.cloudbase.service;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;

import java.util.Map;

/**
 * Prepares a GitHub repository to build for CloudBase: Dockerfile, Actions workflow and webhook.
 */
public interface CiBootstrapService {

    /** Source-details flag set only by the platform; webhook deploys require it. Managed ({@code ci*}) key. */
    String REPO_ACCESS_VERIFIED = "ciRepoAccessVerified";

    /**
     * Mutates/enriches sourceDetails (imageName, ciBootstrapped, …) and may write to GitHub.
     * Returns details map to persist on the service.
     */
    Map<String, Object> bootstrapGitHubService(UserEntity owner, ServiceEntity service);

    /** 403 unless the owner's connected GitHub account may push to the repository (owner or collaborator). */
    void assertCanPush(UserEntity owner, String repositoryUrl);
}
