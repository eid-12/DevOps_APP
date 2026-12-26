package com.cloudbase.service;

import com.cloudbase.dto.LiveEvents.DeploymentChanged;
import com.cloudbase.dto.LiveEvents.LogLineWritten;
import com.cloudbase.dto.LiveEvents.ServiceStatusChanged;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.service.support.AfterCommit;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;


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
        send("/topic/deployments/" + deployment.getServiceId(), DeploymentChanged.of(deployment));
    }

    public void publishServiceStatusUpdate(ServiceEntity service) {
        send("/topic/services/" + service.getProject().getId(), ServiceStatusChanged.of(service));
    }

    public void publishLog(String serviceId, String deploymentId, String logLine) {
        send("/topic/logs/" + serviceId, new LogLineWritten(deploymentId, logLine, System.currentTimeMillis()));
    }

    /** The event is built by the caller, before the commit, so it describes the change that was committed. */
    private void send(String topic, Object event) {
        AfterCommit.run(() -> {
            try {
                messagingTemplate.convertAndSend(topic, event);
            } catch (RuntimeException e) {
                log.debug("Live update on {} not sent: {}", topic, e.getMessage()); // pages still poll
            }
        });
    }
}
