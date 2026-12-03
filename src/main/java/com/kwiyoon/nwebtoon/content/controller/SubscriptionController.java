package com.kwiyoon.nwebtoon.content.controller;

import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.content.dto.SubscriptionResponse;
import com.kwiyoon.nwebtoon.content.service.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/webtoons/{webtoonId}/subscriptions")
public class SubscriptionController {

  private final SubscriptionService subscriptionService;

  @PostMapping
  public SubscriptionResponse subscribe(@CurrentUserId Long userId, @PathVariable Long webtoonId) {
    return subscriptionService.subscribe(webtoonId, userId);
  }

  @DeleteMapping
  public SubscriptionResponse unsubscribe(
      @CurrentUserId Long userId, @PathVariable Long webtoonId) {
    return subscriptionService.unsubscribe(webtoonId, userId);
  }
}
