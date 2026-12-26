package com.cloudbase.service.admin;

import com.cloudbase.dto.AdminDtos.InfrastructureOverview;
import com.cloudbase.dto.PublicDtos.PlatformStatusResponse;
import com.cloudbase.npm.NpmClient;
import com.cloudbase.portainer.HostClient;
import com.cloudbase.portainer.HostSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Locale;

/** How the host is doing: in full for administrators, and as bare counts for the home page. */
@Service
public class PlatformOverviewService {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String UNKNOWN = "—";
    private static final double GB = 1024d * 1024d * 1024d;

    private final HostClient host;
    private final NpmClient npm;

    PlatformOverviewService(HostClient host, NpmClient npm) {
        this.host = host;
        this.npm = npm;
    }

    /** @param error why the host did not answer, or null when it did */
    private record Reading(HostSnapshot host, String error) {
        boolean online() {
            return error == null;
        }

        HostSnapshot.Counts counts() {
            return host.latest();
        }
    }

    public InfrastructureOverview overview() {
        Reading reading = read();
        HostSnapshot.Counts counts = reading.counts();
        String proxy = proxyStatus();
        boolean reachable = reading.online() || "connected".equals(proxy);
        return new InfrastructureOverview(
                reading.online() ? "connected" : "disconnected",
                proxy,
                reachable ? "active" : "unknown",
                counts.runningContainers(),
                counts.containers(),
                counts.stacks(),
                counts.images(),
                counts.volumes(),
                // Without a health check of its own, a running container counts as healthy.
                counts.healthyContainers() == 0 ? counts.runningContainers() : counts.healthyContainers(),
                counts.unhealthyContainers(),
                reading.host().endpointId(),
                orElse(reading.host().name(), "Mini PC"),
                counts.cpus() == null ? UNKNOWN : counts.cpus().toString(),
                counts.memoryBytes() == null ? UNKNOWN : String.format(Locale.US, "%.1f GB", counts.memoryBytes() / GB),
                orElse(counts.dockerVersion(), UNKNOWN),
                reading.error()
        );
    }

    public PlatformStatusResponse publicStatus() {
        Reading reading = read();
        HostSnapshot.Counts counts = reading.counts();
        return new PlatformStatusResponse(reading.online(), counts.runningContainers(), counts.containers(),
                counts.stacks(), counts.images(), counts.volumes());
    }

    private Reading read() {
        try {
            HostSnapshot snapshot = host.snapshot().block(TIMEOUT);
            if (snapshot != null) {
                return new Reading(snapshot, null);
            }
            return new Reading(nothing(), "Portainer is offline");
        } catch (RuntimeException e) {
            return new Reading(nothing(), orElse(e.getMessage(), "Portainer is offline"));
        }
    }

    private String proxyStatus() {
        try {
            return orElse(npm.status().block(TIMEOUT), "disabled");
        } catch (RuntimeException e) {
            return "error";
        }
    }

    private static HostSnapshot nothing() {
        return new HostSnapshot(null, null, null);
    }

    private static String orElse(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }
}
