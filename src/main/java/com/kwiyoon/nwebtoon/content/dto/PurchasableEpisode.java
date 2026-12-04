package com.kwiyoon.nwebtoon.content.dto;

/** 구매하려는 공개된 회차. free면 지금 무료라 차감·열람권이 필요 없다. */
public record PurchasableEpisode(
    Long episodeId, Long webtoonId, int episodeNo, int price, boolean free) {}
