package com.cloudbase.repository;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ServiceRepository extends JpaRepository<ServiceEntity, String> {
    List<ServiceEntity> findByProject_Id(String projectId);

    long countByPreviewOf(String serviceId);

    boolean existsByPreviewOfAndName(String serviceId, String name);

    /** Previews that are neither new nor were deployed since the given time, and have no deploy running. */
    @Query("""
            select s.id from ServiceEntity s
            where s.previewOf is not null
              and s.createdAt < :since
              and not exists (
                select d.id from DeploymentEntity d
                where d.serviceId = s.id and (d.startedAt >= :since or d.finishedAt is null))
            """)
    List<String> findPreviewsUnusedSince(@Param("since") Instant since);

    List<ServiceEntity> findBySourceType(ServiceSourceType sourceType);

    List<ServiceEntity> findByStatus(ServiceStatus status);

    List<ServiceEntity> findBySetupStateInAndCreatedAtBefore(List<String> states, Instant before);

    @Query("select s from ServiceEntity s where lower(s.subdomain) = lower(:value)")
    Optional<ServiceEntity> findBySubdomainIgnoreCase(@Param("value") String value);

    @Query("select s from ServiceEntity s where lower(s.customDomain) = lower(:value)")
    Optional<ServiceEntity> findByCustomDomainIgnoreCase(@Param("value") String value);

    @Query("""
            select case when count(s) > 0 then true else false end from ServiceEntity s
            where lower(s.subdomain) = lower(:value)
               or lower(s.customDomain) = lower(:value)
            """)
    boolean existsDomainIgnoreCase(@Param("value") String value);

    Optional<ServiceEntity> findByNpmProxyHostId(Integer npmProxyHostId);

    @Query("""
            select s from ServiceEntity s
            join fetch s.project p
            where p.ownerId = :ownerId
            """)
    List<ServiceEntity> findByOwnerIdWithProject(@Param("ownerId") String ownerId);

    @Query("""
            select s from ServiceEntity s
            join fetch s.project p
            where s.id = :id
            """)
    Optional<ServiceEntity> findByIdWithProject(@Param("id") String id);

    /** Still on the host although their owner may no longer run anything (admins are exempt). */
    @Query("""
            select s from ServiceEntity s
            join fetch s.project p
            where s.portainerStackId is not null
              and p.ownerId in (
                select u.id from UserEntity u
                where u.role <> com.cloudbase.model.UserRole.ADMIN
                  and (u.deploymentEnabled = false or u.accountStatus <> com.cloudbase.model.AccountStatus.ACTIVE))
            """)
    List<ServiceEntity> findDeployedOfBlockedOwners();

    @Query("select s from ServiceEntity s join fetch s.project")
    List<ServiceEntity> findAllWithProject();

    @Query("select s from ServiceEntity s join fetch s.project p where p.id = :projectId")
    List<ServiceEntity> findByProjectIdWithProject(@Param("projectId") String projectId);

    @Query("""
            select distinct s.project.id from ServiceEntity s
            where s.portainerStackId is not null
              and s.sourceType <> com.cloudbase.model.ServiceSourceType.DATABASE
            """)
    List<String> findProjectIdsWithDeployedApps();

    /**
     * Record the status Docker reports, unless something else changed it since it was read: a page view must never
     * overwrite the DEPLOYING or STOPPED another request just set.
     */
    @Transactional
    @Modifying
    @Query("update ServiceEntity s set s.status = :live where s.id = :id and s.status = :seen")
    int updateStatusIfUnchanged(@Param("id") String id, @Param("seen") ServiceStatus seen, @Param("live") ServiceStatus live);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ServiceEntity s
            set s.status = com.cloudbase.model.ServiceStatus.STOPPED,
                s.portainerStackId = null,
                s.npmProxyHostId = null
            where s.id = :id
            """)
    int markStoppedClearRuntime(@Param("id") String id);
}
