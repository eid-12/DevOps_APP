package com.cloudbase.controller;

import com.cloudbase.dto.BackupResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.security.DeployRateLimiter;
import com.cloudbase.service.backup.BackupService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/** Backups of a service's data. Making and restoring one answer 202; the list shows how they go. */
@RestController
@RequestMapping("/api/projects/services/{serviceId}/backups")
public class BackupController {

    private final BackupService backups;
    private final DeployRateLimiter rateLimiter;

    public BackupController(BackupService backups, DeployRateLimiter rateLimiter) {
        this.backups = backups;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping
    public List<BackupResponse> list(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return backups.list(serviceId, user).stream().map(BackupResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackupResponse create(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        rateLimiter.acquire(user.getId());
        return BackupResponse.from(backups.create(serviceId, user));
    }

    @PostMapping("/{backupId}/restore")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackupResponse restore(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                  @PathVariable String backupId) {
        rateLimiter.acquire(user.getId());
        return BackupResponse.from(backups.restore(serviceId, backupId, user));
    }

    @DeleteMapping("/{backupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                       @PathVariable String backupId) {
        backups.delete(serviceId, backupId, user);
    }

    /** Written straight to the response: a backup can be larger than the API's memory. */
    @GetMapping("/{backupId}/file")
    public void download(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                         @PathVariable String backupId, HttpServletResponse response) throws IOException {
        rateLimiter.acquire(user.getId());
        BackupService.Download download = backups.download(serviceId, backupId, user);
        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + download.fileName() + "\"");
        if (download.size() >= 0) {
            response.setContentLengthLong(download.size());
        }
        backups.send(download, response.getOutputStream());
    }
}
