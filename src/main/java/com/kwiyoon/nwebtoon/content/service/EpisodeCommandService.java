package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.domain.Episode;
import com.kwiyoon.nwebtoon.content.domain.Image;
import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.dto.EpisodeCreateRequest;
import com.kwiyoon.nwebtoon.content.dto.EpisodeDetailResponse;
import com.kwiyoon.nwebtoon.content.dto.EpisodeUpdateRequest;
import com.kwiyoon.nwebtoon.content.dto.ImageRequest;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 작가의 회차 등록·수정. */
@Service
@RequiredArgsConstructor
@Transactional
public class EpisodeCommandService {

  private final WebtoonRepository webtoonRepository;
  private final EpisodeRepository episodeRepository;
  private final Clock clock;

  public EpisodeDetailResponse register(Long webtoonId, Long userId, EpisodeCreateRequest request) {
    LocalDateTime now = LocalDateTime.now(clock);
    Webtoon webtoon = findOwnWebtoon(webtoonId, userId);
    LocalDateTime openAt = KstTime.toLocal(request.openAt());
    LocalDateTime freeAt = KstTime.toLocal(request.freeAt());
    Episode.validateSchedule(openAt, freeAt, request.price(), now);
    List<Image> images = toImages(request.images());

    if (episodeRepository.existsByWebtoon_IdAndEpisodeNo(webtoonId, request.episodeNo())) {
      throw duplicated();
    }
    Episode episode =
        new Episode(
            webtoon,
            request.episodeNo(),
            request.title(),
            request.thumbnail().toImage(),
            openAt,
            freeAt,
            request.price(),
            images);
    try {
      // 동시에 같은 회차 번호가 들어오면 (작품, 회차 번호) 고유 제약이 두 번째를 막는다
      episodeRepository.saveAndFlush(episode);
    } catch (DataIntegrityViolationException e) {
      // 회차 번호 고유 제약 위반만 409. 그 밖의 저장 오류는 그대로 올린다
      if (String.valueOf(e.getMostSpecificCause().getMessage())
          .contains("uk_episodes_webtoon_episode_no")) {
        throw duplicated();
      }
      throw e;
    }
    return EpisodeDetailResponse.from(webtoonId, episode);
  }

  public EpisodeDetailResponse update(
      Long webtoonId, int episodeNo, Long userId, EpisodeUpdateRequest request) {
    findOwnWebtoon(webtoonId, userId);
    // 잠금을 잡은 뒤의 최신 상태와 그 뒤에 읽은 "지금"으로 판단한다 (공개 직전 수정·동시 수정 대비)
    Episode episode =
        episodeRepository
            .findForUpdate(webtoonId, episodeNo)
            .orElseThrow(() -> ApiException.notFound("EPISODE_NOT_FOUND", "회차를 찾을 수 없습니다"));
    LocalDateTime now = LocalDateTime.now(clock);

    if (request.title() != null) {
      episode.changeTitle(request.title());
    }
    if (request.thumbnail() != null) {
      episode.changeThumbnail(request.thumbnail().toImage());
    }
    if (request.changesSchedule()) {
      episode.reschedule(
          request.openAt() != null ? KstTime.toLocal(request.openAt()) : episode.getOpenAt(),
          request.freeAt() != null ? KstTime.toLocal(request.freeAt()) : episode.getFreeAt(),
          request.price() != null ? request.price() : episode.getPrice(),
          now);
    }
    if (request.images() != null) {
      List<Image> images = toImages(request.images());
      // 옛 이미지 삭제를 먼저 DB에 반영해야 (회차, 순서) 고유 제약과 부딪히지 않는다
      episode.clearImages();
      episodeRepository.flush();
      episode.replaceImages(images);
    }
    episodeRepository.flush();
    return EpisodeDetailResponse.from(webtoonId, episode);
  }

  private Webtoon findOwnWebtoon(Long webtoonId, Long userId) {
    Webtoon webtoon =
        webtoonRepository
            .findById(webtoonId)
            .orElseThrow(() -> ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다"));
    if (!webtoon.getAuthorId().equals(userId)) {
      throw new ApiException(HttpStatus.FORBIDDEN, "NOT_AUTHOR", "작품의 작가만 할 수 있습니다");
    }
    return webtoon;
  }

  private static List<Image> toImages(List<ImageRequest> requests) {
    List<Image> images = requests.stream().map(ImageRequest::toImage).toList();
    Episode.validateImages(images);
    return images;
  }

  private static ApiException duplicated() {
    return new ApiException(HttpStatus.CONFLICT, "EPISODE_NO_DUPLICATED", "이미 있는 회차 번호입니다");
  }
}
