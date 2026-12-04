package com.kwiyoon.nwebtoon.cookie.dto;

import java.time.OffsetDateTime;

/** 잔액은 넣지 않는다. 재구매가 처음과 같은 응답을 받게 하기 위해서다. */
public record PurchaseResponse(
    Long webtoonId, int episodeNo, int cookieUsed, OffsetDateTime purchasedAt) {}
