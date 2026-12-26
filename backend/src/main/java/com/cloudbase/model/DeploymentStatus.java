package com.cloudbase.model;

import java.util.List;

public enum DeploymentStatus {
    QUEUED,
    BUILDING,
    DEPLOYING,
    SUCCESS,
    FAILED,
    CANCELLED;

    /** A deployment in one of these is still being worked on. */
    public static final List<DeploymentStatus> IN_FLIGHT = List.of(QUEUED, BUILDING, DEPLOYING);

    public boolean isInFlight() {
        return IN_FLIGHT.contains(this);
    }
}
