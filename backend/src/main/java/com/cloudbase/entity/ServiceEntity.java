package com.cloudbase.entity;

import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.DynamicUpdate;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;

@Entity
@DynamicUpdate // only changed columns: concurrent writers do not undo each other's fields
@Table(name = "services")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ServiceEntity {

    /** Creation progress: PENDING_CI, PENDING_DEPLOY, FAILED or DONE. Advances only after a step succeeded. */
    @Column(name = "setup_state", nullable = false, length = 16)
    @Builder.Default
    private String setupState = "DONE";

    /** Requested custom domain awaiting DNS proof; never routed. */
    @Column(name = "custom_domain_pending", length = 255)
    private String customDomainPending;

    /** Value the owner publishes as TXT _cloudbase-challenge.&lt;domain&gt; = cloudbase-verify=&lt;token&gt;. */
    @Column(name = "custom_domain_token", length = 64)
    private String customDomainToken;

    @Column(name = "custom_domain_requested_at")
    private Instant customDomainRequestedAt;

    @Column(name = "custom_domain_verified_at")
    private Instant customDomainVerifiedAt;

    /** Held stopped by the platform while this service's network isolation could not be proven. */
    @Column(name = "quarantined", nullable = false)
    @Builder.Default
    private boolean quarantined = false;

    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", nullable = false)
    private ProjectEntity project;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ServiceSourceType sourceType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> sourceDetails;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ServiceStatus status;

    /** The service whose other branch this one tries, or null for an ordinary service. */
    @Column(name = "preview_of", length = 36)
    private String previewOf;

    private String subdomain;

    /** Optional user-owned hostname (e.g. app.example.com). Platform *.baseDomain stays opaque. */
    private String customDomain;

    private Integer portainerStackId;
    private Integer npmProxyHostId;
    private String containerName;
    private Integer containerPort;

    @Builder.Default
    private boolean envPendingDeploy = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> envVars;

    private String volumeMountPath;
    private Integer volumeSizeGb;

    private int quotaMemoryMb;
    private int quotaCpuMilli;
    private int quotaStorageGb;

    private String latestDeploymentId;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public String getProjectId() {
        return project != null ? project.getId() : null;
    }
}
