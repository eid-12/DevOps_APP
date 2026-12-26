package com.cloudbase.dto;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.model.BackupKind;
import com.cloudbase.model.BackupStatus;

import java.time.Instant;

public record BackupResponse(
        String id,
        BackupKind kind,
        BackupStatus status,
        Long sizeBytes,
        String message,
        Instant createdAt,
        Instant restoredAt
) {
    public static BackupResponse from(BackupEntity b) {
        return new BackupResponse(b.getId(), b.getKind(), b.getStatus(), b.getSizeBytes(), b.getMessage(),
                b.getCreatedAt(), b.getRestoredAt());
    }
}
