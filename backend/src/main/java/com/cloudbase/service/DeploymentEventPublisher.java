package com.cloudbase.service;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.service.support.AfterCommit;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Publishes deployment status events via WebSocket/STOMP, once the change is committed: a page that reloads on the
 * event must find the new state. Frontend subscribes to /topic/deployments/{serviceId}.
 */
@Service
public class DeploymentEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DeploymentEventPublisher.class);

    private final SimpMessagingTemplate messagingTemplate;

    public DeploymentEventPublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public void publishDeploymentUpdate(DeploymentEntity deployment) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("deploymentId", deployment.getId());
        payload.put("serviceId", deployment.getServiceId());
        payload.put("projectId", deployment.getProjectId());
        payload.put("status", deployment.getStatus().name());
        payload.put("stage", deployment.getStage());
        payload.put("errorMessage", deployment.getErrorMessage());
        payload.put("startedAt", deployment.getStartedAt() != null ? deployment.getStartedAt().toString() : null);
        payload.put("finishedAt", deployment.getFinishedAt() != null ? deployment.getFinishedAt().toString() : null);
        send("/topic/deployments/" + deployment.getServiceId(), payload);
    }

    public void publishServiceStatusUpdate(ServiceEntity service) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("serviceId", service.getId());
        payload.put("name", service.getName());
        payload.put("status", service.getStatus().name());
        send("/topic/services/" + service.getProject().getId(), payload);
    }

    public void publishLog(String serviceId, String deploymentId, String logLine) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("deploymentId", deploymentId);
        payload.put("line", logLine);
        payload.put("ts", System.currentTimeMillis());
        send("/topic/logs/" + serviceId, payload);
    }

    private void send(String topic, Map<String, Object> payload) {
        AfterCommit.run(() -> {
            try {
                messagingTemplate.convertAndSend(topic, payload);
            } catch (RuntimeException e) {
                log.debug("Live update on {} not sent: {}", topic, e.getMessage()); // pages still poll
            }
        });
    }
}
