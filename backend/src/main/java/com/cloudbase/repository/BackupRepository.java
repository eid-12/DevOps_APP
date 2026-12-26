package com.cloudbase.repository;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.model.BackupStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BackupRepository extends JpaRepository<BackupEntity, String> {

    List<BackupEntity> findByServiceIdOrderByCreatedAtDesc(String serviceId);

    Optional<BackupEntity> findByIdAndServiceId(String id, String serviceId);

    List<BackupEntity> findByStatusIn(Collection<BackupStatus> statuses);

    boolean existsByServiceIdAndStatusIn(String serviceId, Collection<BackupStatus> statuses);

    /**
     * Running services that keep data and had no daily backup (nor an attempt) since the given time: databases, and
     * apps with a volume.
     */
    @Query("""
            select s.id from ServiceEntity s
            where s.status = com.cloudbase.model.ServiceStatus.RUNNING
              and s.quarantined = false
              and s.portainerStackId is not null
              and (s.sourceType = com.cloudbase.model.ServiceSourceType.DATABASE
                   or (s.volumeMountPath is not null and s.volumeMountPath <> ''))
              and not exists (
                select b.id from BackupEntity b
                where b.serviceId = s.id
                  and (b.status in :busy
                       or (b.kind = com.cloudbase.model.BackupKind.DAILY and b.createdAt > :since)))
            """)
    List<String> findServicesDue(@Param("since") Instant since, @Param("busy") Collection<BackupStatus> busy);
}
