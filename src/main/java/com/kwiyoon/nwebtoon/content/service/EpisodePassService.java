package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.EpisodeAccess;
import com.kwiyoon.nwebtoon.content.domain.EpisodePass;
import com.kwiyoon.nwebtoon.content.dto.PurchasableEpisode;
import com.kwiyoon.nwebtoon.content.repository.EpisodePassRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 회차 구매에 필요한 content 정보와 열람권 발급을 다른 패키지(cookie)에 내주는 창구. */
@Service
@RequiredArgsConstructor
public class EpisodePassService {

  private final EpisodeRepository episodeRepository;
  private final EpisodePassRepository episodePassRepository;

  /** 공개된 회차만. 없거나 공개 전이면 404 (공개 전 회차는 존재를 숨긴다). */
  @Transactional(readOnly = true)
  public PurchasableEpisode findOpened(Long webtoonId, int episodeNo, LocalDateTime now) {
    Episode e =
        episodeRepository
            .findByWebtoon_IdAndEpisodeNoAndOpenAtLessThanEqual(webtoonId, episodeNo, now)
            .orElseThrow(() -> ApiException.notFound("EPISODE_NOT_FOUND", "회차를 찾을 수 없습니다"));
    return new PurchasableEpisode(
        e.getId(),
        webtoonId,
        e.getEpisodeNo(),
        e.getPrice(),
        e.accessAt(now) == EpisodeAccess.FREE);
  }

  /** 이미 가진 열람권의 구매 시각. */
  @Transactional(readOnly = true)
  public Optional<LocalDateTime> findPurchasedAt(Long userId, Long episodeId) {
    return episodePassRepository
        .findByUserIdAndEpisodeId(userId, episodeId)
        .map(EpisodePass::getPurchasedAt);
  }

  /** 열람권 발급. 호출하는 쪽의 트랜잭션에 참여해 쿠키 차감과 함께 성공하거나 함께 실패한다. */
  @Transactional
  public LocalDateTime issue(Long userId, Long episodeId) {
    return episodePassRepository.saveAndFlush(new EpisodePass(userId, episodeId)).getPurchasedAt();
  }
}
