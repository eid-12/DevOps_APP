package com.cloudbase.service.impl;

import com.cloudbase.entity.NotificationEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.NotificationRepository;
import com.cloudbase.service.NotificationService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final org.springframework.messaging.simp.SimpMessagingTemplate messaging;

    public NotificationServiceImpl(NotificationRepository notificationRepository,
                                   org.springframework.messaging.simp.SimpMessagingTemplate messaging) {
        this.notificationRepository = notificationRepository;
        this.messaging = messaging;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listFor(UserEntity user) {
        return notificationRepository.findTop50ByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .map(this::toMap)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public long unreadCount(UserEntity user) {
        return notificationRepository.countByUserIdAndReadFalse(user.getId());
    }

    @Override
    public void markRead(UserEntity user, String id) {
        NotificationEntity n = notificationRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        if (!user.getId().equals(n.getUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your notification");
        }
        n.setRead(true);
        notificationRepository.save(n);
    }

    @Override
    public void markAllRead(UserEntity user) {
        notificationRepository.markAllRead(user.getId());
    }

    @Override
    public void notifyUser(String userId, String title, String body, String href) {
        if (userId == null || userId.isBlank()) return;
        NotificationEntity n = NotificationEntity.builder()
                .id("n-" + UUID.randomUUID().toString().substring(0, 10))
                .userId(userId)
                .title(title == null ? "CloudBase" : truncate(title, 200))
                .body(body == null ? "" : truncate(body, 1000))
                .href(href == null || href.isBlank() ? null : truncate(href, 500))
                .read(false)
                .build();
        notificationRepository.save(n);
        pingAfterCommit(userId);
    }

    /**
     * Tells the owner's open pages that their inbox changed, so the bell updates at once instead of on its next poll.
     * The event carries no content (the page reads the inbox over the authenticated API) and is sent only after the
     * notification is committed, so the read that follows finds it.
     */
    private void pingAfterCommit(String userId) {
        Runnable ping = () -> {
            try {
                messaging.convertAndSend("/topic/users/" + userId, Map.of("inbox", "changed"));
            } catch (RuntimeException e) {
                // live updates are a convenience; the bell still polls
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            ping.run();
                        }
                    });
        } else {
            ping.run();
        }
    }

    private Map<String, Object> toMap(NotificationEntity n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getId());
        m.put("title", n.getTitle());
        m.put("body", n.getBody());
        m.put("href", n.getHref());
        m.put("read", n.isRead());
        m.put("createdAt", n.getCreatedAt() != null ? n.getCreatedAt().toString() : null);
        return m;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
