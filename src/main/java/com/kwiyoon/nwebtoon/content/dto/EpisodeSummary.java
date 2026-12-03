package com.kwiyoon.nwebtoon.content.dto;

/** 알림함 등 다른 패키지가 보여 줄 회차 요약. */
public record EpisodeSummary(
    Long episodeId, Long webtoonId, String webtoonTitle, int episodeNo, String thumbnailUrl) {}
