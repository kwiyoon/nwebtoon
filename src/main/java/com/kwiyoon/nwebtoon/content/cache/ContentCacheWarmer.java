package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.common.cache.CacheUnavailableException;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository.OpeningSoon;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 공개가 임박한 회차의 캐시를 미리 채운다. 공개 시각에 독자가 한꺼번에 몰리기 전에 요일별 목록·작품 회차 목록·회차 이미지 목록을 Redis와 앱 메모리에 올려 두어,
 * 몰리는 순간 첫 요청들이 DB로 가지 않게 한다.
 *
 * <p>대상은 구독자 수 상위 N개(기본 20) 작품 가운데 lead 안에 공개되는 회차가 있는 것이다. 공개까지 {@value #FORCE_SECONDS}초 이하로 남은
 * 회차의 키는 이미 있어도 DB에서 다시 읽어 새 만료 시간(45~55초)으로 담는다. 그래야 공개 시점에 키가 적어도 약 한 주기를 뺀 만료 시간만큼 남는다. 그보다 먼
 * 회차는 없을 때만 채운다. 공개 전 회차도 공개 시각과 함께 그대로 담기고, 응답할 때 공개 시각으로 거르는 규칙은 바꾸지 않는다.
 *
 * <p>미리 채우기는 독자 요청이 아니라서 지표에는 path=warmup으로 따로 잡힌다. Redis 호출이 실패하면 DB로 돌아가지 않고 이번 실행을 멈춘다.
 */
@Slf4j
@Component
public class ContentCacheWarmer {

  private static final String METRIC = "nwebtoon.cache.warmup";
  // 공개까지 이 시간 이하로 남은 키는 만료 시간을 새로 주려고 강제로 다시 읽는다
  static final long FORCE_SECONDS = 60;

  private final EpisodeRepository episodeRepository;
  private final WeekdayWebtoonsCache weekdayCache;
  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final EpisodeImagesCache episodeImagesCache;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final boolean cacheEnabled;
  private final Duration lead;
  private final int topWebtoons;

  public ContentCacheWarmer(
      EpisodeRepository episodeRepository,
      WeekdayWebtoonsCache weekdayCache,
      WebtoonEpisodesCache webtoonEpisodesCache,
      EpisodeImagesCache episodeImagesCache,
      MeterRegistry meterRegistry,
      Clock clock,
      @Value("${nwebtoon.cache.enabled:true}") boolean cacheEnabled,
      @Value("${nwebtoon.cache.warmup.lead:5m}") Duration lead,
      @Value("${nwebtoon.cache.warmup.top-webtoons:20}") int topWebtoons) {
    this.episodeRepository = episodeRepository;
    this.weekdayCache = weekdayCache;
    this.webtoonEpisodesCache = webtoonEpisodesCache;
    this.episodeImagesCache = episodeImagesCache;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.cacheEnabled = cacheEnabled;
    this.lead = lead;
    this.topWebtoons = topWebtoons;
  }

  /** 한 번 돌린 결과. 건드린 키 수다 (이미 있던 키 포함). */
  public record Result(int episodes, int weekdayKeys, int webtoonKeys, int imageKeys) {}

  @FunctionalInterface
  private interface Warm<K> {
    void run(K key, boolean force);
  }

  /** 지금부터 lead 안에 공개되는 상위 작품 회차의 캐시와 오늘 요일의 목록을 채운다. 캐시를 껐으면 아무것도 하지 않는다. */
  public Result warmUp() {
    if (!cacheEnabled) {
      return new Result(0, 0, 0, 0);
    }
    LocalDateTime now = LocalDateTime.now(clock);
    LocalDateTime forceUntil = now.plusSeconds(FORCE_SECONDS);
    List<OpeningSoon> opening = episodeRepository.findOpeningBetween(now, now.plus(lead));

    // 구독자 수 상위 작품만 대상으로 한다
    Set<Long> topIds = new HashSet<>();
    opening.stream()
        .sorted(Comparator.comparingLong(OpeningSoon::getSubscriberCount).reversed())
        .map(OpeningSoon::getWebtoonId)
        .distinct()
        .limit(topWebtoons)
        .forEach(topIds::add);

    // 값이 true면 공개가 임박해 강제로 다시 읽는 키
    Map<Weekday, Boolean> weekdays = new EnumMap<>(Weekday.class);
    // 오늘 요일 목록은 공개 임박 회차와 상관없이 한 번 채운다 (키 7개 이하)
    weekdays.put(Weekday.values()[now.getDayOfWeek().getValue() - 1], false);
    Map<Long, Boolean> webtoons = new LinkedHashMap<>();
    Map<Long, Boolean> episodes = new LinkedHashMap<>();
    for (OpeningSoon o : opening) {
      if (!topIds.contains(o.getWebtoonId())) {
        continue;
      }
      boolean force = !o.getOpenAt().isAfter(forceUntil);
      weekdays.merge(o.getWeekday(), force, Boolean::logicalOr);
      webtoons.merge(o.getWebtoonId(), force, Boolean::logicalOr);
      episodes.merge(o.getEpisodeId(), force, Boolean::logicalOr);
    }

    int weekdayKeys = 0;
    int webtoonKeys = 0;
    int imageKeys = 0;
    try {
      weekdayKeys = warm("weekday-webtoons", weekdays, weekdayCache::warm);
      webtoonKeys = warm("webtoon-episodes", webtoons, webtoonEpisodesCache::warm);
      imageKeys = warm("episode-images", episodes, episodeImagesCache::warm);
    } catch (CacheUnavailableException e) {
      // Redis가 안 되면 키마다 DB로 돌아가지 않고 이번 실행을 멈춘다. 경고는 한 번만 남기고 다음 주기에 다시 시도한다
      log.warn("캐시 미리 채우기 중단: Redis 호출 실패, 원인={}", e.toString());
    }
    Result result = new Result(episodes.size(), weekdayKeys, webtoonKeys, imageKeys);
    log.info(
        "캐시 미리 채우기: 공개 임박 회차 {}개, 요일 목록 {}개, 작품 회차 목록 {}개, 회차 이미지 {}개",
        result.episodes(),
        weekdayKeys,
        webtoonKeys,
        imageKeys);
    return result;
  }

  // Redis 오류(CacheUnavailableException)는 올려 실행을 멈추고, 그 밖에 키 하나가 실패하면 나머지는 계속 채운다
  private <K> int warm(String cacheName, Map<K, Boolean> keys, Warm<K> warmer) {
    int done = 0;
    try {
      for (Map.Entry<K, Boolean> entry : keys.entrySet()) {
        try {
          warmer.run(entry.getKey(), entry.getValue());
          done++;
        } catch (CacheUnavailableException e) {
          throw e;
        } catch (RuntimeException e) {
          log.warn(
              "캐시 미리 채우기 실패: cache={}, key={}, 원인={}", cacheName, entry.getKey(), e.toString());
        }
      }
    } finally {
      if (done > 0) {
        meterRegistry.counter(METRIC, "cache", cacheName).increment(done);
      }
    }
    return done;
  }
}
