package com.cloudbase.service.deploy;

import com.cloudbase.email.EmailService;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.service.CustomerMessages;
import com.cloudbase.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Tells the owner how a deploy ended: inbox always, email by preference. Never affects the deploy itself. */
@Component
class DeployOutcomeNotifier {

    private static final Logger log = LoggerFactory.getLogger(DeployOutcomeNotifier.class);

    private final ServiceRepository services;
    private final UserRepository users;
    private final NotificationService notifications;
    private final EmailService email;

    DeployOutcomeNotifier(ServiceRepository services, UserRepository users, NotificationService notifications,
                          EmailService email) {
        this.services = services;
        this.users = users;
        this.notifications = notifications;
        this.email = email;
    }

    void succeeded(String serviceId) {
        notify(serviceId, true, null);
    }

    void failed(String serviceId, String rawError) {
        failed(serviceId, rawError, false);
    }

    void failed(String serviceId, String rawError, boolean previousRuns) {
        notify(serviceId, false, CustomerMessages.deployFailure(rawError, previousRuns));
    }

    private void notify(String serviceId, boolean success, String failure) {
        try {
            ServiceEntity service = services.findByIdWithProject(serviceId).orElse(null);
            if (service == null) return;
            String ownerId = service.getProject().getOwnerId();
            String href = "/projects/" + service.getProject().getId() + "/services/" + serviceId;
            notifications.notifyUser(ownerId, success ? "Deploy succeeded" : "Deploy failed",
                    success ? service.getName() + " is running." : service.getName() + ": " + failure, href);

            UserEntity owner = users.findById(ownerId).orElse(null);
            if (owner == null || !(success ? owner.isNotifyEmailDeployments() : owner.isNotifyEmailFailures())) return;
            email.sendDeployResult(owner.getEmail(), owner.getName(), service.getName(), success,
                    success ? service.getName() + " is running." : failure, href);
        } catch (RuntimeException e) {
            log.warn("Deploy notification skipped for {}: {}", serviceId, e.getMessage());
        }
    }
}
