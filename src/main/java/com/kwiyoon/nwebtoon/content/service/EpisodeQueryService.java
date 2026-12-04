package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.cache.CachedEpisodeImages;
import com.kwiyoon.nwebtoon.content.cache.CachedWebtoonEpisodes;
import com.kwiyoon.nwebtoon.content.cache.CachedWebtoonEpisodes.Row;
import com.kwiyoon.nwebtoon.content.cache.EpisodeImagesCache;
import com.kwiyoon.nwebtoon.content.cache.WebtoonEpisodesCache;
import com.kwiyoon.nwebtoon.content.domain.EpisodeAccess;
import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import com.kwiyoon.nwebtoon.content.repository.EpisodePassRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EpisodeQueryService {

  private final EpisodePassRepository episodePassRepository;
  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final EpisodeImagesCache episodeImagesCache;
  private final ContentCacheLoader cacheLoader;
  private final Clock clock;

  /**
   * 회차 보기. 공개 전 회차는 없는 회차와 같이 404. 유료 구간 회차는 열람권이 있어야 이미지를 준다. 바깥 트랜잭션 없이, 캐시 조회는 트랜잭션 밖에서 하고 열람권
   * 확인만 짧은 읽기 한 번이다.
   */
  public EpisodeViewResponse view(Long webtoonId, int episodeNo, Long userId) {
    LocalDateTime now = LocalDateTime.now(clock);
    CachedWebtoonEpisodes cached =
        webtoonEpisodesCache.get(webtoonId, () -> cacheLoader.loadWebtoonEpisodes(webtoonId));
    if (cached == null) {
      throw ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다");
    }
    Row episode =
        cached
            .findOpened(episodeNo, now)
            .orElseThrow(() -> ApiException.notFound("EPISODE_NOT_FOUND", "회차를 찾을 수 없습니다"));

    if (episode.accessAt(now) == EpisodeAccess.PAID
        && !episodePassRepository.existsByUserIdAndEpisodeId(userId, episode.id())) {
      throw new PurchaseRequiredException(
          webtoonId, episode.episodeNo(), episode.price(), episode.freeAt());
    }

    // 이전·다음 회차는 공개된 회차 중에서 고른다 (회차 번호 오름차순 목록)
    List<Row> opened = cached.openedAt(now);
    Integer prev = null;
    Integer next = null;
    for (Row row : opened) {
      if (row.episodeNo() < episodeNo) {
        prev = row.episodeNo();
      } else if (row.episodeNo() > episodeNo && next == null) {
        next = row.episodeNo();
      }
    }

    CachedEpisodeImages images =
        episodeImagesCache.get(episode.id(), () -> cacheLoader.loadEpisodeImages(episode.id()));
    if (images == null) {
      throw ApiException.notFound("EPISODE_NOT_FOUND", "회차를 찾을 수 없습니다");
    }
    return new EpisodeViewResponse(
        webtoonId,
        episode.episodeNo(),
        episode.title(),
        images.images(),
        prev,
        next,
        KstTime.toOffset(episode.openAt()));
  }
}
