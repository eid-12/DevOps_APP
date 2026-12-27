package com.cloudbase.entity;

import com.cloudbase.model.BackupKind;
import com.cloudbase.model.BackupStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.DynamicUpdate;
import lombok.*;

import java.time.Instant;

/** One backup of a service's data; its file carries the same id. */
@Entity
@DynamicUpdate // only changed columns: concurrent writers do not undo each other's fields
@Table(name = "service_backups")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class BackupEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "service_id", nullable = false, length = 36)
    private String serviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BackupKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BackupStatus status;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    /** What the owner should know about it: why it failed, or how its last restore went. */
    @Column(length = 500)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "restored_at")
    private Instant restoredAt;
}
