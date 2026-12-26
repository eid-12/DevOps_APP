package com.cloudbase.portainer;

import com.cloudbase.portainer.ContainerDetails.State;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A deleted service's data counts as gone only once its folder was seen empty. */
class VolumeWipeTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);

    private final ContainerClient containers = mock(ContainerClient.class);
    private final VolumeClient volumes = new VolumeClient(mock(PortainerConnection.class), containers);

    VolumeWipeTest() {
        when(containers.createAndStart(startsWith("cb-wipe-"), any(), any(), any())).thenReturn(Mono.empty());
        when(containers.remove(any())).thenReturn(Mono.empty());
    }

    private static Mono<ContainerDetails> helper(String status, Integer exitCode) {
        return Mono.just(new ContainerDetails(null, new State(status, "running".equals(status), exitCode, null), null, null, null));
    }

    @Test
    void waitsForALargeFolderInsteadOfStoppingHalfway() {
        when(containers.find(any())).thenReturn(helper("running", 0), helper("running", 0), helper("exited", 0));
        volumes.wipeFolder("/data/u1/svc").block(LIMIT);
        verify(containers).remove(startsWith("cb-wipe-"));
    }

    @Test
    void aFolderThatIsNotEmptyAfterwardsIsAnError() {
        when(containers.find(any())).thenReturn(helper("exited", 1));
        RuntimeException e = assertThrows(RuntimeException.class, () -> volumes.wipeFolder("/data/u1/svc").block(LIMIT));
        assertTrue(e.getMessage().contains("Could not empty /data/u1/svc"), e.getMessage());
    }

    @Test
    void aHelperThatNeverStartedIsAnErrorToo() {
        when(containers.createAndStart(any(), any(), any(), any())).thenReturn(Mono.error(new IllegalStateException("no space")));
        assertThrows(RuntimeException.class, () -> volumes.wipeFolder("/data/u1/svc").block(LIMIT));
        verify(containers, never()).remove(any());
    }
}
