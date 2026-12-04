package com.kwiyoon.nwebtoon.content.controller;

import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.content.dto.EpisodeCreateRequest;
import com.kwiyoon.nwebtoon.content.dto.EpisodeDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.EpisodeUpdateRequest;
import com.kwiyoon.nwebtoon.content.service.EpisodeCommandService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 작가의 회차 등록·수정. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/webtoons/{webtoonId}/episodes")
public class EpisodeController {

  private final EpisodeCommandService episodeCommandService;

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public EpisodeDetailResponse register(
      @CurrentUserId Long userId,
      @PathVariable Long webtoonId,
      @Valid @RequestBody EpisodeCreateRequest request) {
    return episodeCommandService.register(webtoonId, userId, request);
  }

  @PatchMapping("/{episodeNo}")
  public EpisodeDetailResponse update(
      @CurrentUserId Long userId,
      @PathVariable Long webtoonId,
      @PathVariable int episodeNo,
      @Valid @RequestBody EpisodeUpdateRequest request) {
    return episodeCommandService.update(webtoonId, episodeNo, userId, request);
  }
}
