package com.kwiyoon.nwebtoon.cookie.controller;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.common.web.PageSize;
import com.kwiyoon.nwebtoon.cookie.dto.ChargeRequest;
import com.kwiyoon.nwebtoon.cookie.dto.ChargeResponse;
import com.kwiyoon.nwebtoon.cookie.dto.CookieBalanceResponse;
import com.kwiyoon.nwebtoon.cookie.dto.PurchaseResponse;
import com.kwiyoon.nwebtoon.cookie.service.CookieService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CookieController {

  private final CookieService cookieService;

  @PostMapping("/api/v1/users/me/cookies/charges")
  public ChargeResponse charge(
      @CurrentUserId Long userId,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @Valid @RequestBody ChargeRequest request) {
    return cookieService.charge(userId, parseKey(idempotencyKey), request.amount());
  }

  @GetMapping("/api/v1/users/me/cookies")
  public CookieBalanceResponse balance(
      @CurrentUserId Long userId,
      @RequestParam(required = false) Long cursor,
      @RequestParam(required = false) Long size) {
    return cookieService.balance(userId, cursor, PageSize.of(size));
  }

  @PostMapping("/api/v1/webtoons/{webtoonId}/episodes/{episodeNo}/purchases")
  public PurchaseResponse purchase(
      @CurrentUserId Long userId, @PathVariable Long webtoonId, @PathVariable int episodeNo) {
    return cookieService.purchase(userId, webtoonId, episodeNo);
  }

  // UUID 표준 형식(8-4-4-4-12)만 받는다. 저장은 소문자 표준 표기로 통일된다
  private static UUID parseKey(String raw) {
    if (raw == null
        || !raw.matches(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
      throw new ApiException(
          HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key 헤더에 UUID가 필요합니다");
    }
    return UUID.fromString(raw);
  }
}
