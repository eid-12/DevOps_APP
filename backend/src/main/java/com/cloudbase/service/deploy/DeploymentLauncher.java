package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.support.AfterCommit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a new deployment in the caller's transaction and hands it to the pipeline once that commits. The caller
 * gets the QUEUED row back at once; nothing slow happens while the request, or a database lock, is held.
 */
@Component
public class DeploymentLauncher {

    private final DeploymentRecorder recorder;
    private final ServiceVariableResolver variables;
    private final ComposeGenerator compose;
    private final DeploymentPipeline pipeline;

    public DeploymentLauncher(DeploymentRecorder recorder, ServiceVariableResolver variables, ComposeGenerator compose,
                              DeploymentPipeline pipeline) {
        this.recorder = recorder;
        this.variables = variables;
        this.compose = compose;
        this.pipeline = pipeline;
    }

    /** @param service loaded in this transaction, with the owner lock held */
    @Transactional(propagation = Propagation.MANDATORY)
    public DeploymentEntity launch(ServiceEntity service, DeploymentRecorder.Origin origin) {
        if (service.getContainerName() == null || service.getContainerName().isBlank()) {
            service.setContainerName(compose.resolveContainerName(service));
        }
        if (service.getContainerPort() == null) {
            service.setContainerPort(compose.resolveContainerPort(service));
        }
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            variables.ensureDatabaseSecrets(service);
        }
        variables.mergeSharedVariables(service);
        String composeFile = compose.generateCompose(service, service.getProject().getOwnerId(), origin.imageTag());

        recorder.cancelInFlight(service.getId(), "Cancelled — superseded by a new deploy");
        DeploymentEntity deployment = recorder.open(service, origin, DeploymentStatus.QUEUED,
                service.getSourceType() == ServiceSourceType.GITHUB ? ServiceStatus.BUILDING : ServiceStatus.DEPLOYING,
                composeFile);
        recorder.stage(deployment.getId(), DeploymentStatus.QUEUED, "queued",
                "Deploy queued (" + (origin.triggeredBy() == null ? "manual" : origin.triggeredBy()) + ")");

        String serviceId = service.getId();
        String deploymentId = deployment.getId();
        AfterCommit.run(() -> pipeline.enqueue(serviceId, deploymentId));
        return deployment;
    }
}
