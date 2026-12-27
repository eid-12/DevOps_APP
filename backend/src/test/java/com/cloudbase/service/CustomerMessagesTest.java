package com.cloudbase.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a service owner reads when a deploy fails: what happened and what to do, never the platform's insides. */
class CustomerMessagesTest {

    @Test
    void platformOutagesSayItIsOnOurSide() {
        for (String raw : List.of(
                "Connection refused: getsockopt: localhost/[0:0:0:0:0:0:0:1]:9000",
                "io.netty.channel.ConnectTimeoutException: connection timed out: manage.cloudbase.website/104.21.1.1:443",
                "500 Internal Server Error from POST https://manage.cloudbase.website/api/endpoints/3/docker/... HTTP 530",
                "PrematureCloseException: Connection prematurely closed BEFORE response")) {
            assertEquals(CustomerMessages.PLATFORM_UNREACHABLE, CustomerMessages.deployFailure(raw), raw);
        }
    }

    @Test
    void missingOrPrivateImagesSaySo() {
        for (String raw : List.of(
                "Error response from daemon: pull access denied for acme/private, repository does not exist",
                "manifest for nginx:no-such-tag not found: manifest unknown",
                "Portainer stack create failed: failed to deploy a stack: compose up operation failed: Error response from daemon: "
                        + "failed to resolve reference \"docker.io/library/nginx:nope\": docker.io/library/nginx:nope: not found",
                "GitHub image ghcr.io/o/r:abc1234 not found yet")) {
            assertEquals(CustomerMessages.IMAGE_NOT_FOUND, CustomerMessages.deployFailure(raw), raw);
        }
    }

    @Test
    void aRegistryThatDoesNotAnswerIsNamed() {
        for (String raw : List.of(
                "Portainer stack create failed (500): {\"details\":\"failed to resolve reference \\\"docker.io/library/nginx:1\\\": failed to do request: Head \\\"https://registry-1.docker.io/v2/library/nginx/manifests/1\\\": dial tcp: i/o timeout\"}",
                "Get \"https://registry-1.docker.io/v2/\": context deadline exceeded",
                "Get \"https://registry-1.docker.io/v2/\": net/http: TLS handshake timeout")) {
            assertEquals(CustomerMessages.REGISTRY_UNREACHABLE, CustomerMessages.deployFailure(raw), raw);
        }
    }

    @Test
    void theOwnersAppIsNotReportedAsOurOutage() {
        assertEquals(CustomerMessages.APP_NOT_ANSWERING, CustomerMessages.deployFailure("App not reachable yet (HTTP 502)"));
        assertEquals(CustomerMessages.APP_NOT_ANSWERING, CustomerMessages.deployFailure("App response empty - not reachable yet"));
        String stopped = CustomerMessages.deployFailure("Container is exited (exit=137, OOMKilled)");
        assertTrue(stopped.contains("stopped right after starting") && stopped.contains("exit code 137"), stopped);
    }

    @Test
    void ourOwnClearMessagesPassThroughWithoutRawDetails() {
        String quota = "Free plan deploy limit reached for this month. Upgrade or wait for the next cycle.";
        assertEquals(quota, CustomerMessages.deployFailure(quota));
        String registry = "Images must come from a public registry (Docker Hub, ghcr.io or another public host), not a local or private address";
        assertEquals(registry, CustomerMessages.deployFailure(registry));
        String withDetails = CustomerMessages.deployFailure("Deploy failed while creating the container stack. Details: 500 from http://10.0.0.5:9000/api/stacks");
        assertFalse(withDetails.contains("10.0.0.5") || withDetails.contains("/api/") || withDetails.contains(":9000"), withDetails);
    }

    @Test
    void anythingNamingInternalsBecomesAGeneralMessage() {
        for (String raw : List.of(
                "Portainer stack not found",
                "Container 'cb-svc-1234' was not created after stack deploy",
                "java.lang.NullPointerException at com.cloudbase.Foo",
                "")) {
            String shown = CustomerMessages.deployFailure(raw);
            assertFalse(shown.toLowerCase().contains("portainer") || shown.contains("cb-svc") || shown.contains("java."), shown);
        }
        assertEquals(CustomerMessages.PLATFORM_FAILED, CustomerMessages.deployFailure(null));
    }
}
