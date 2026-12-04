package com.kwiyoon.nwebtoon.stat.dto;

/** 작품 번호와 그날 조회수. 작품 정보는 담지 않는다 (붙이는 것은 content). */
public record WebtoonViewCount(Long webtoonId, long viewCount) {}
