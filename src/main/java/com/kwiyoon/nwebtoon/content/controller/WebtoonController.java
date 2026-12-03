package com.kwiyoon.nwebtoon.content.controller;

import com.kwiyoon.nwebtoon.common.web.CurrentUserId;
import com.kwiyoon.nwebtoon.common.web.PageSize;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.WebtoonListResponse;
import com.kwiyoon.nwebtoon.content.service.EpisodeOrder;
import com.kwiyoon.nwebtoon.content.service.EpisodeQueryService;
import com.kwiyoon.nwebtoon.content.service.WebtoonQueryService;
import com.kwiyoon.nwebtoon.content.service.WebtoonSort;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/webtoons")
public class WebtoonController {

  private final WebtoonQueryService webtoonQueryService;
  private final EpisodeQueryService episodeQueryService;

  @GetMapping
  public WebtoonListResponse list(
      @RequestParam Weekday weekday, @RequestParam(defaultValue = "POPULAR") WebtoonSort sort) {
    return webtoonQueryService.listByWeekday(weekday, sort);
  }

  @GetMapping("/{webtoonId}")
  public WebtoonDetailResponse detail(
      @CurrentUserId Long userId,
      @PathVariable Long webtoonId,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(required = false) Integer size,
      @RequestParam(defaultValue = "DESC") EpisodeOrder order) {
    return webtoonQueryService.detail(webtoonId, userId, page, PageSize.of(size), order);
  }

  @GetMapping("/{webtoonId}/episodes/{episodeNo}")
  public EpisodeViewResponse view(
      @CurrentUserId Long userId, @PathVariable Long webtoonId, @PathVariable int episodeNo) {
    return episodeQueryService.view(webtoonId, episodeNo, userId);
  }
}
