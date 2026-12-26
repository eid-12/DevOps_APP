package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Docker returns HTTP 200 for failed pulls and reports the failure inside the JSON stream. */
class PullStreamErrorTest {

    @Test
    void successfulPullStreamHasNoError() {
        String ok = "{\"status\":\"Pulling from tenant/app\",\"id\":\"abc1234\"}\n"
                + "{\"status\":\"Digest: sha256:aaaa\"}\n"
                + "{\"status\":\"Status: Downloaded newer image for ghcr.io/tenant/app:abc1234\"}\n";
        assertNull(ImageClient.pullError(ok));
    }

    @Test
    void deniedPullIsReportedAsAnError() {
        String denied = "{\"status\":\"Pulling from tenant/app\"}\n"
                + "{\"errorDetail\":{\"message\":\"denied\"},\"error\":\"Head \\\"https://ghcr.io/v2/tenant/app/manifests/abc1234\\\": denied\"}\n";
        assertEquals("Head \"https://ghcr.io/v2/tenant/app/manifests/abc1234\": denied", ImageClient.pullError(denied));
        String plain = "{\"error\":\"unauthorized: authentication required\"}";
        assertEquals("unauthorized: authentication required", ImageClient.pullError(plain));
    }

    @Test
    void emptyOrTruncatedStreamsCannotAuthorizeUseOfACachedPrivateImage() {
        for (String body : new String[]{"", "\n", "{}", "null", "{\"status\":\"Pulling from tenant/app\"}\n",
                "{\"status\":\"Digest: sha256:aaaa\"}\n", "not-json"}) {
            assertNotNull(ImageClient.pullError(body), body);
        }
    }

    @Test
    void aConfirmedUpToDateImageIsSuccessful() {
        assertNull(ImageClient.pullError(
                "{\"status\":\"Status: Image is up to date for ghcr.io/tenant/app:abc1234\"}\n"));
    }

    @Test
    void errorDetailWithoutTopLevelErrorStillFails() {
        assertEquals("denied", ImageClient.pullError("{\"errorDetail\":{\"message\":\"denied\"}}"));
    }
}
