package com.cloudbase.service;

import com.cloudbase.dto.AdminDtos.AuditLogEntry;
import com.cloudbase.entity.AuditLogEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AuditAction;
import com.cloudbase.repository.AuditLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Who did what in Admin. Written in the same transaction as the change, so neither exists without the other. */
@Service
@Transactional
public class AuditService {

    private final AuditLogRepository entries;

    public AuditService(AuditLogRepository entries) {
        this.entries = entries;
    }

    public void record(UserEntity actor, AuditAction action, String target, String details) {
        entries.save(AuditLogEntity.builder()
                .id("aud-" + UUID.randomUUID().toString().substring(0, 8))
                .actorName(actor != null && actor.getName() != null ? actor.getName() : "System")
                .actorEmail(actor != null && actor.getEmail() != null ? actor.getEmail() : "system@cloudbase.dev")
                .action(action)
                .target(target != null ? target : "")
                .details(details != null ? details : "")
                .build());
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public List<AuditLogEntry> list() {
        return entries.findAllByOrderByTimestampDesc().stream()
                .map(e -> new AuditLogEntry(e.getId(), e.getTimestamp() == null ? null : e.getTimestamp().toString(),
                        e.getActorName(), e.getActorEmail(), e.getAction().name(), e.getTarget(), e.getDetails()))
                .toList();
    }
}
