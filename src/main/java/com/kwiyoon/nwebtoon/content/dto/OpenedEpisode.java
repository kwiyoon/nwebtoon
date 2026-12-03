package com.kwiyoon.nwebtoon.content.dto;

import java.time.LocalDateTime;

/** 알림을 보내야 하는 공개된 회차. 다른 패키지에 엔티티 대신 넘긴다. */
public record OpenedEpisode(Long episodeId, Long webtoonId, int episodeNo, LocalDateTime openAt) {}
