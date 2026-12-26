package com.cloudbase.service.app;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.ci.CiBootstrapService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceDetailsTest {

    private static ServiceEntity service(ServiceSourceType type, Map<String, Object> details) {
        return ServiceEntity.builder().id("s").name("db").sourceType(type).sourceDetails(new HashMap<>(details)).build();
    }

    @Test
    void theImageAndBuildStatusOfAGitHubServiceCannotBeForged() {
        for (String key : new String[]{"imageName", "ciBootstrapped", CiBootstrapService.REPO_ACCESS_VERIFIED}) {
            Map<String, Object> forged = Map.of("repositoryUrl", "https://github.com/a/b", key, "x");
            assertThrows(ResponseStatusException.class, () -> SourceDetails.forCreate(ServiceSourceType.GITHUB, "n", forged), key);
            assertThrows(ResponseStatusException.class,
                    () -> SourceDetails.forUpdate(service(ServiceSourceType.GITHUB, Map.of()), forged), key);
        }
    }

    @Test
    void aNewRepositoryLosesTheOldAccessCheck() {
        ServiceEntity service = service(ServiceSourceType.GITHUB, Map.of("repositoryUrl", "https://github.com/a/b",
                CiBootstrapService.REPO_ACCESS_VERIFIED, true));
        assertEquals(true, SourceDetails.forUpdate(service, Map.of("branch", "dev")).get(CiBootstrapService.REPO_ACCESS_VERIFIED));
        assertFalse(SourceDetails.forUpdate(service, Map.of("repositoryUrl", "https://github.com/a/other"))
                .containsKey(CiBootstrapService.REPO_ACCESS_VERIFIED));
    }

    @Test
    void aDatabaseKeepsWhatItsDataDependsOn() {
        Map<String, Object> fixed = Map.of("dbType", "POSTGRESQL", "containerPort", 5432,
                ComposeGenerator.DB_NAME_KEY, "shop", ComposeGenerator.HOST_NAME_KEY, "shop");
        Map<String, Object> edited = SourceDetails.forUpdate(service(ServiceSourceType.DATABASE, fixed), Map.of(
                "dbType", "MYSQL", "containerPort", 1, ComposeGenerator.DB_NAME_KEY, "x", ComposeGenerator.HOST_NAME_KEY, "x"));
        assertEquals(fixed, edited);
    }

    @Test
    void aSetupResultKeepsWhatChangedMeanwhile() {
        Map<String, Object> merged = SourceDetails.withSetupResult(
                Map.of("imageTag", "new", "branch", "dev", "ciMessage", "old", "ciStale", true),
                Map.of("imageTag", "old", "branch", "main", "ciMessage", "ready", "imageName", "ghcr.io/a/b", "autoDeploy", true));
        assertEquals(Map.of("imageTag", "new", "branch", "dev", "ciMessage", "ready", "imageName", "ghcr.io/a/b",
                "autoDeploy", true), merged);
    }

    @Test
    void onlyBuildSettingsNeedANewBuildSetup() {
        assertTrue(SourceDetails.buildChanged(Map.of("branch", "main"), Map.of("branch", "dev")));
        assertFalse(SourceDetails.buildChanged(Map.of("imageTag", "1"), Map.of("imageTag", "2")));
    }
}
