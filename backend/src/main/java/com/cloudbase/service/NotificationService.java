package com.cloudbase.service;

import com.cloudbase.dto.LiveEvents.InboxChanged;
import com.cloudbase.dto.NotificationDtos.NotificationResponse;
import com.cloudbase.entity.NotificationEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.NotificationRepository;
import com.cloudbase.service.support.AfterCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/** The inbox behind the bell. */
@Service
@Transactional
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final int MAX_TITLE = 200;
    private static final int MAX_BODY = 1000;
    private static final int MAX_LINK = 500;

    private final NotificationRepository notifications;
    private final SimpMessagingTemplate messaging;

    public NotificationService(NotificationRepository notifications, SimpMessagingTemplate messaging) {
        this.notifications = notifications;
        this.messaging = messaging;
    }

    @Transactional(readOnly = true)
    public List<NotificationResponse> list(UserEntity user) {
        return notifications.findTop50ByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .map(NotificationResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public long unreadCount(UserEntity user) {
        return notifications.countByUserIdAndReadFalse(user.getId());
    }

    /** Another user's notification is answered like one that does not exist. */
    public void markRead(UserEntity user, String id) {
        NotificationEntity notification = notifications.findById(id)
                .filter(n -> user.getId().equals(n.getUserId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        notification.setRead(true);
    }

    public void markAllRead(UserEntity user) {
        notifications.markAllRead(user.getId());
    }

    public void notifyUser(String userId, String title, String body, String href) {
        if (!StringUtils.hasText(userId)) {
            return;
        }
        notifications.save(NotificationEntity.builder()
                .id("n-" + UUID.randomUUID().toString().substring(0, 10))
                .userId(userId)
                .title(title == null ? "CloudBase" : shorten(title, MAX_TITLE))
                .body(body == null ? "" : shorten(body, MAX_BODY))
                .href(StringUtils.hasText(href) ? shorten(href, MAX_LINK) : null)
                .read(false)
                .build());
        AfterCommit.run(() -> ping(userId));
    }

    /**
     * Tells the owner's open pages to look at the inbox again. It carries no content: the page reads the inbox over
     * the authenticated API.
     */
    private void ping(String userId) {
        try {
            messaging.convertAndSend("/topic/users/" + userId, InboxChanged.NOW);
        } catch (MessagingException e) {
            log.debug("Inbox ping for {} not sent: {}", userId, e.getMessage()); // the bell still polls
        }
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
