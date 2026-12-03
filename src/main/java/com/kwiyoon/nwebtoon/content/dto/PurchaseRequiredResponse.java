package com.kwiyoon.nwebtoon.content.dto;

import java.time.OffsetDateTime;

/** 유료 구간 회차를 구매하지 않은 독자에게 주는 403 응답 본문. */
public record PurchaseRequiredResponse(
    String code, String message, Long webtoonId, int episodeNo, int price, OffsetDateTime freeAt) {}
