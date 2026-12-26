package com.cloudbase.repository;

import com.cloudbase.entity.ProjectEntity;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface ProjectRepository extends JpaRepository<ProjectEntity, String> {
    List<ProjectEntity> findByOwnerId(String ownerId);

    @EntityGraph(attributePaths = "services")
    Optional<ProjectEntity> findWithServicesById(String id);

    @EntityGraph(attributePaths = "services")
    List<ProjectEntity> findWithServicesByOwnerId(String ownerId);

    @EntityGraph(attributePaths = "services")
    @Query("select p from ProjectEntity p")
    List<ProjectEntity> findAllWithServices();
}
