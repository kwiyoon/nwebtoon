package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import java.util.List;

/** 회차 하나의 이미지 목록 (보이는 순서대로). */
public record CachedEpisodeImages(List<EpisodeViewResponse.Image> images) {}
