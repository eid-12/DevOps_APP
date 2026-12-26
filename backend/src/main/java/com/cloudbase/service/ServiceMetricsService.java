package com.cloudbase.service;

import com.cloudbase.dto.RuntimeDtos.MetricPoint;
import com.cloudbase.dto.RuntimeDtos.ResourceUsage;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.ServiceMetricEntity;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.repository.ServiceMetricRepository;
import com.cloudbase.repository.ServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * Persists CPU/RAM samples so Metrics charts survive beyond the current browser session
 * (up to ~30 days). Cascades away with the service row.
 */
@Service
public class ServiceMetricsService {

    private static final Logger log = LoggerFactory.getLogger(ServiceMetricsService.class);
    /** Keep at most one month; older rows are deleted daily. */
    private static final Duration RETENTION = Duration.ofDays(30);
    private static final int MAX_CHART_POINTS = 180;

    private final ServiceMetricRepository metricRepository;
    private final ServiceRepository serviceRepository;
    private final ContainerRuntimeService containerRuntime;

    public ServiceMetricsService(
            ServiceMetricRepository metricRepository,
            ServiceRepository serviceRepository,
            ContainerRuntimeService containerRuntime
    ) {
        this.metricRepository = metricRepository;
        this.serviceRepository = serviceRepository;
        this.containerRuntime = containerRuntime;
    }

    @Transactional
    public void record(String serviceId, ResourceUsage usage) {
        metricRepository.save(ServiceMetricEntity.builder()
                .serviceId(serviceId)
                .recordedAt(Instant.now())
                .cpuPercent(usage.cpuPercent())
                .memoryUsageMb(usage.memoryUsageMb())
                .memoryLimitMb(usage.memoryLimitMb())
                .memoryPercent(usage.memoryPercent())
                .build());
    }

    public List<MetricPoint> history(String serviceId, String range) {
        Instant since = Instant.now().minus(rangeToDuration(range));
        List<ServiceMetricEntity> rows = metricRepository
                .findByServiceIdAndRecordedAtGreaterThanEqualOrderByRecordedAtAsc(serviceId, since);
        return thinOut(rows, MAX_CHART_POINTS).stream()
                .map(row -> new MetricPoint(row.getRecordedAt().toEpochMilli(), row.getCpuPercent(),
                        row.getMemoryUsageMb(), row.getMemoryLimitMb(), row.getMemoryPercent()))
                .toList();
    }

    /** Reads every running service each minute, so the charts fill up even when nobody has them open. */
    @Scheduled(fixedDelayString = "${cloudbase.metrics.poll-ms:60000}", initialDelayString = "45000")
    public void collectRunningServices() {
        for (ServiceEntity service : serviceRepository.findByStatus(ServiceStatus.RUNNING)) {
            try {
                containerRuntime.usage(service).ifPresent(usage -> record(service.getId(), usage));
            } catch (RuntimeException e) {
                log.debug("No metrics sample for {}: {}", service.getId(), e.toString());
            }
        }
    }

    @Scheduled(cron = "0 20 3 * * *")
    @Transactional
    public void pruneOldSamples() {
        Instant cutoff = Instant.now().minus(RETENTION);
        int deleted = metricRepository.deleteOlderThan(cutoff);
        if (deleted > 0) {
            log.info("Pruned {} service metric samples older than {}", deleted, cutoff);
        }
    }

    private static Duration rangeToDuration(String range) {
        String r = range == null ? "1h" : range.trim().toLowerCase(Locale.ROOT);
        return switch (r) {
            case "6h" -> Duration.ofHours(6);
            case "1d", "24h" -> Duration.ofDays(1);
            case "7d" -> Duration.ofDays(7);
            case "30d" -> Duration.ofDays(30);
            default -> Duration.ofHours(1);
        };
    }

    /** At most {@code max} rows, evenly spread, always with the first and the last. */
    private static <T> List<T> thinOut(List<T> rows, int max) {
        if (rows.size() <= max) {
            return rows;
        }
        double step = (rows.size() - 1.0) / (max - 1.0);
        return IntStream.range(0, max).mapToObj(i -> rows.get((int) Math.round(i * step))).toList();
    }
}
