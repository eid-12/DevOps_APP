package com.cloudbase.dto;

import com.cloudbase.entity.NotificationEntity;

import java.time.Instant;

/** The inbox behind the bell. */
public final class NotificationDtos {

    private NotificationDtos() {
    }

    public record NotificationResponse(String id, String title, String body, String href, boolean read, Instant createdAt) {
        public static NotificationResponse from(NotificationEntity n) {
            return new NotificationResponse(n.getId(), n.getTitle(), n.getBody(), n.getHref(), n.isRead(), n.getCreatedAt());
        }
    }

    public record UnreadCountResponse(long count) {
    }
}
