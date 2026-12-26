package com.cloudbase.service;

import com.cloudbase.dto.PlanDtos.PlanResponse;
import com.cloudbase.dto.PlanDtos.UsageResponse;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ProjectRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** The Free plan: what it includes, what an account uses, and refusing what does not fit. Admins have no limits. */
@Service
public class PlanQuotaService {

    private static final Duration USAGE_WINDOW = Duration.ofDays(30);

    private final ProjectRepository projectRepository;
    private final ServiceRepository serviceRepository;
    private final DeploymentRepository deploymentRepository;
    private final UserRepository userRepository;

    public PlanQuotaService(
            ProjectRepository projectRepository,
            ServiceRepository serviceRepository,
            DeploymentRepository deploymentRepository,
            UserRepository userRepository
    ) {
        this.projectRepository = projectRepository;
        this.serviceRepository = serviceRepository;
        this.deploymentRepository = deploymentRepository;
        this.userRepository = userRepository;
    }

    public PlanResponse plan() {
        return new PlanResponse(FreePlanLimits.PLAN_NAME, FreePlanLimits.PRICE_LABEL,
                FreePlanLimits.PROJECTS_SOFT, FreePlanLimits.SERVICES_SOFT, true, true,
                FreePlanLimits.MEMORY_MB, FreePlanLimits.CPU_MILLI, FreePlanLimits.STORAGE_GB,
                FreePlanLimits.DEPLOYMENTS_SOFT, true, true, false);
    }

    @Transactional(readOnly = true)
    public UsageResponse usageOf(UserEntity user) {
        List<String> projectIds = projectRepository.findByOwnerId(user.getId()).stream().map(ProjectEntity::getId).toList();
        List<ServiceEntity> services = serviceRepository.findByOwnerIdWithProject(user.getId());
        int running = (int) services.stream().filter(s -> s.getStatus() == ServiceStatus.RUNNING).count();
        long deploys = projectIds.isEmpty() ? 0 : deploymentRepository.countByProjectIdInAndStartedAtGreaterThanEqual(
                projectIds, Instant.now().minus(USAGE_WINDOW));
        Reserved reserved = Reserved.by(services);
        return new UsageResponse(projectIds.size(), services.size(), running,
                reserved.cpuMilli(), FreePlanLimits.CPU_MILLI,
                reserved.memoryMb(), FreePlanLimits.MEMORY_MB,
                reserved.storageGb(), FreePlanLimits.STORAGE_GB,
                (int) deploys);
    }

    /** A new project or service is refused while the account is already over a limit (after a limit was lowered, say). */
    public void requireWithinLimits(UserEntity user) {
        if (isAdmin(user)) return;
        Reserved now = reservedBy(user);
        if (now.memoryMb() > FreePlanLimits.MEMORY_MB
                || now.storageGb() > FreePlanLimits.STORAGE_GB
                || now.cpuMilli() > FreePlanLimits.CPU_MILLI) {
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,
                    "Over Free plan resource limits. Downsize RAM/CPU/storage before adding more. See Billing.");
        }
    }

    /**
     * Refuses a change that would take the account over a limit; making something smaller is always allowed. Runs in
     * the caller's write transaction: the owner's row stays locked until it commits, so of two requests at once the
     * second already counts what the first one took.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRoomFor(UserEntity user, int memoryMb, int storageGb, int cpuMilli) {
        if (isAdmin(user)) return;
        userRepository.lockById(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        Reserved now = reservedBy(user);
        requireRoom("RAM", "MB", now.memoryMb(), memoryMb, FreePlanLimits.MEMORY_MB);
        requireRoom("storage", "GB", now.storageGb(), storageGb, FreePlanLimits.STORAGE_GB);
        requireRoom("CPU", "m", now.cpuMilli(), cpuMilli, FreePlanLimits.CPU_MILLI);
    }

    private static void requireRoom(String what, String unit, int reserved, int extra, int limit) {
        if (extra > 0 && reserved + extra > limit) {
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Free plan limit reached: " + what + " (max "
                    + limit + " " + unit + ", " + Math.max(0, limit - reserved) + " " + unit
                    + " left). Delete resources or see Billing.");
        }
    }

    private Reserved reservedBy(UserEntity user) {
        return Reserved.by(serviceRepository.findByOwnerIdWithProject(user.getId()));
    }

    private static boolean isAdmin(UserEntity user) {
        return user != null && user.getRole() == UserRole.ADMIN;
    }

    /** What an account's services may use together, running or not. */
    private record Reserved(int memoryMb, int cpuMilli, int storageGb) {
        static Reserved by(List<ServiceEntity> services) {
            int memory = 0;
            int cpu = 0;
            int storage = 0;
            for (ServiceEntity service : services) {
                memory += Math.max(0, service.getQuotaMemoryMb());
                cpu += Math.max(0, service.getQuotaCpuMilli());
                storage += service.getVolumeSizeGb() == null ? 0 : Math.max(0, service.getVolumeSizeGb());
            }
            return new Reserved(memory, cpu, storage);
        }
    }
}
