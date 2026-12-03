package com.kwiyoon.nwebtoon.notification.dto;

import com.kwiyoon.nwebtoon.notification.domain.NotificationType;
import java.time.OffsetDateTime;

public record NotificationItem(
    Long notificationId,
    NotificationType type,
    Long webtoonId,
    String webtoonTitle,
    int episodeNo,
    String thumbnailUrl,
    OffsetDateTime createdAt) {}
