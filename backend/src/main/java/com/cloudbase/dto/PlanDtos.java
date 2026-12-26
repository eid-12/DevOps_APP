package com.cloudbase.dto;

/** The plan every account is on, and what an account uses of it. */
public final class PlanDtos {

    private PlanDtos() {
    }

    /** Memory, CPU and storage are enforced; the counts are only guidance, which is what the "unlimited" flags say. */
    public record PlanResponse(
            String name,
            String priceLabel,
            int projectsLimit,
            int servicesLimit,
            boolean projectsUnlimited,
            boolean servicesUnlimited,
            int memoryMbLimit,
            int cpuMilliLimit,
            int storageGbLimit,
            int deploymentsLimit,
            boolean deploymentsUnlimited,
            boolean customDomains,
            boolean prioritySupport
    ) {
    }

    public record UsageResponse(
            int projects,
            int services,
            int runningServices,
            int cpuMilliUsed,
            int cpuMilliLimit,
            int memoryMbUsed,
            int memoryMbLimit,
            int storageGbUsed,
            int storageGbLimit,
            int deploymentsThisMonth
    ) {
    }
}
