package com.kwiyoon.nwebtoon.notification.controller;

import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.common.web.PageSize;
import com.kwiyoon.nwebtoon.notification.dto.NotificationPageResponse;
import com.kwiyoon.nwebtoon.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class NotificationController {

  private final NotificationService notificationService;

  @GetMapping("/api/v1/users/me/notifications")
  public NotificationPageResponse inbox(
      @CurrentUserId Long userId,
      @RequestParam(required = false) Long cursor,
      @RequestParam(required = false) Long size) {
    return notificationService.inbox(userId, cursor, PageSize.of(size));
  }
}
