package com.cloudbase.dto;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;

/** What open pages are told over the WebSocket. */
public final class LiveEvents {

    private LiveEvents() {
    }

    public record DeploymentChanged(
            String deploymentId,
            String serviceId,
            String projectId,
            String status,
            String stage,
            String errorMessage,
            String startedAt,
            String finishedAt
    ) {
        public static DeploymentChanged of(DeploymentEntity d) {
            return new DeploymentChanged(d.getId(), d.getServiceId(), d.getProjectId(), d.getStatus().name(), d.getStage(),
                    d.getErrorMessage(), text(d.getStartedAt()), text(d.getFinishedAt()));
        }
    }

    public record ServiceStatusChanged(String serviceId, String name, String status) {
        public static ServiceStatusChanged of(ServiceEntity service) {
            return new ServiceStatusChanged(service.getId(), service.getName(), service.getStatus().name());
        }
    }

    /** @param ts epoch milliseconds */
    public record LogLineWritten(String deploymentId, String line, long ts) {
    }

    /** Says only that there is something new; the page reads the inbox over the authenticated API. */
    public record InboxChanged(String inbox) {
        public static final InboxChanged NOW = new InboxChanged("changed");
    }

    private static String text(Object time) {
        return time == null ? null : time.toString();
    }
}
