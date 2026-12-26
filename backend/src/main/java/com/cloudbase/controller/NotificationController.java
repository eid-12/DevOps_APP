package com.cloudbase.controller;

import com.cloudbase.dto.NotificationDtos.NotificationResponse;
import com.cloudbase.dto.NotificationDtos.UnreadCountResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.service.NotificationService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The signed-in person's own inbox. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public List<NotificationResponse> list(@AuthenticationPrincipal UserEntity user) {
        return notifications.list(user);
    }

    @GetMapping("/unread-count")
    public UnreadCountResponse unread(@AuthenticationPrincipal UserEntity user) {
        return new UnreadCountResponse(notifications.unreadCount(user));
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@AuthenticationPrincipal UserEntity user, @PathVariable String id) {
        notifications.markRead(user, id);
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead(@AuthenticationPrincipal UserEntity user) {
        notifications.markAllRead(user);
    }
}
