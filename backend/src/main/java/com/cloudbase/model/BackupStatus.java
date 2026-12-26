package com.cloudbase.model;

import java.util.List;

public enum BackupStatus {
    RUNNING,
    READY,
    /** Usable, and its data is being put back right now. */
    RESTORING,
    FAILED;

    public static final List<BackupStatus> BUSY = List.of(RUNNING, RESTORING);
}
