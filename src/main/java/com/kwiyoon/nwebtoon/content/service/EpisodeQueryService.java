package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.EpisodeAccess;
import com.kwiyoon.nwebtoon.content.dto.EpisodeViewResponse;
import com.kwiyoon.nwebtoon.content.repository.EpisodePassRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EpisodeQueryService {

  private final WebtoonRepository webtoonRepository;
  private final EpisodeRepository episodeRepository;
  private final EpisodePassRepository episodePassRepository;
  private final Clock clock;

  /** 회차 보기. 공개 전 회차는 없는 회차와 같이 404. 유료 구간 회차는 열람권이 있어야 이미지를 준다. */
  @Transactional(readOnly = true)
  public EpisodeViewResponse view(Long webtoonId, int episodeNo, Long userId) {
    LocalDateTime now = LocalDateTime.now(clock);
    if (!webtoonRepository.existsById(webtoonId)) {
      throw ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다");
    }
    Episode episode =
        episodeRepository
            .findByWebtoon_IdAndEpisodeNoAndOpenAtLessThanEqual(webtoonId, episodeNo, now)
            .orElseThrow(() -> ApiException.notFound("EPISODE_NOT_FOUND", "회차를 찾을 수 없습니다"));

    if (episode.accessAt(now) == EpisodeAccess.PAID
        && !episodePassRepository.existsByUserIdAndEpisodeId(userId, episode.getId())) {
      throw new PurchaseRequiredException(webtoonId, episode);
    }

    return new EpisodeViewResponse(
        webtoonId,
        episode.getEpisodeNo(),
        episode.getTitle(),
        episode.getImages().stream()
            .map(i ->
                new EpisodeViewResponse.Image(
                    i.getSeq(),
                    i.getImage().getUrl(),
                    i.getImage().getWidth(),
                    i.getImage().getHeight()))
            .toList(),
        episodeRepository.findPrevEpisodeNo(webtoonId, episodeNo, now),
        episodeRepository.findNextEpisodeNo(webtoonId, episodeNo, now),
        KstTime.toOffset(episode.getOpenAt()));
  }
}
