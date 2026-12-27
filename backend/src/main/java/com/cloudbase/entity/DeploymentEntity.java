package com.cloudbase.entity;

import com.cloudbase.model.DeploymentStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.DynamicUpdate;
import lombok.*;

import java.time.Instant;

@Entity
@DynamicUpdate // only changed columns: concurrent writers do not undo each other's fields
@Table(name = "deployments")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class DeploymentEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private String serviceId;

    @Column(nullable = false)
    private String projectId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeploymentStatus status;

    private String triggeredBy;
    private String commitSha;
    private String imageTag;

    /** The whole image of a Docker service, as name:tag; null for other services. */
    @Column(length = 400)
    private String image;

    private String rollbackOf;
    private Integer portainerStackId;

    @Column(columnDefinition = "TEXT")
    private String composeSnapshot;

    private Instant startedAt;
    private Instant finishedAt;

    @Column(columnDefinition = "TEXT")
    private String logs;

    /** Short failure reason for UI (also mirrored into logs). */
    @Column(columnDefinition = "TEXT")
    private String errorMessage;

    /** Last pipeline stage: queued, building, deploying, verify, success, failed. */
    @Column(length = 40)
    private String stage;
}
