package com.kwiyoon.nwebtoon.cookie.dto;

import com.kwiyoon.nwebtoon.cookie.domain.CookieHistoryType;
import java.time.OffsetDateTime;

/** 수량은 부호 포함 (충전 +, 사용 −). 사용 내역에만 작품 번호·회차 번호가 있다. */
public record CookieHistoryItem(
    Long historyId,
    CookieHistoryType type,
    int amount,
    Long webtoonId,
    Integer episodeNo,
    OffsetDateTime createdAt) {}
