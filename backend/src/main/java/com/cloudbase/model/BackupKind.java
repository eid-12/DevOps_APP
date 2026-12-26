package com.cloudbase.model;

/** Why a backup was made. */
public enum BackupKind {
    DAILY,
    MANUAL,
    /** Made just before older data replaced the current data, so a restore can itself be undone. */
    BEFORE_RESTORE
}
