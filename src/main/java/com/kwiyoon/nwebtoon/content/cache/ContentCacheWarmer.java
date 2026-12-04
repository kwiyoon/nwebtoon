package com.kwiyoon.nwebtoon.content.cache;

import com.kwiyoon.nwebtoon.content.domain.Weekday;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository;
import com.kwiyoon.nwebtoon.content.repository.EpisodeRepository.OpeningSoon;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 공개가 임박한 회차의 캐시를 미리 채운다. 공개 시각에 독자가 한꺼번에 몰리기 전에 요일별 목록·작품 회차 목록·회차 이미지 목록을 Redis와 앱 메모리에 올려 두어,
 * 몰리는 순간 첫 요청들이 DB로 가지 않게 한다.
 *
 * <p>일반 조회와 같은 캐시 경로로 부르므로 이미 있는 키는 아무것도 하지 않는다(같은 서버 안에서는 동시에 불러오는 요청도 하나로 합쳐진다). 공개 전 회차도 공개 시각과
 * 함께 그대로 담기고, 응답할 때 공개 시각으로 거르는 규칙은 바꾸지 않는다.
 */
@Slf4j
@Component
public class ContentCacheWarmer {

  private static final String METRIC = "nwebtoon.cache.warmup";

  private final EpisodeRepository episodeRepository;
  private final WeekdayWebtoonsCache weekdayCache;
  private final WebtoonEpisodesCache webtoonEpisodesCache;
  private final EpisodeImagesCache episodeImagesCache;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final boolean cacheEnabled;
  private final Duration lead;

  public ContentCacheWarmer(
      EpisodeRepository episodeRepository,
      WeekdayWebtoonsCache weekdayCache,
      WebtoonEpisodesCache webtoonEpisodesCache,
      EpisodeImagesCache episodeImagesCache,
      MeterRegistry meterRegistry,
      Clock clock,
      @Value("${nwebtoon.cache.enabled:true}") boolean cacheEnabled,
      @Value("${nwebtoon.cache.warmup.lead:5m}") Duration lead) {
    this.episodeRepository = episodeRepository;
    this.weekdayCache = weekdayCache;
    this.webtoonEpisodesCache = webtoonEpisodesCache;
    this.episodeImagesCache = episodeImagesCache;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.cacheEnabled = cacheEnabled;
    this.lead = lead;
  }

  /** 한 번 돌린 결과. 건드린 키 수다 (이미 있던 키 포함). */
  public record Result(int episodes, int weekdayKeys, int webtoonKeys, int imageKeys) {}

  /** 지금부터 lead 안에 공개되는 회차의 캐시와 오늘 요일의 목록을 채운다. 캐시를 껐으면 아무것도 하지 않는다. */
  public Result warmUp() {
    if (!cacheEnabled) {
      return new Result(0, 0, 0, 0);
    }
    LocalDateTime now = LocalDateTime.now(clock);
    List<OpeningSoon> opening = episodeRepository.findOpeningBetween(now, now.plus(lead));

    Set<Weekday> weekdays = EnumSet.noneOf(Weekday.class);
    // 오늘 요일 목록은 공개 임박 회차와 상관없이 한 번 채운다 (키 7개 이하)
    weekdays.add(Weekday.values()[now.getDayOfWeek().getValue() - 1]);
    Set<Long> webtoonIds = new HashSet<>();
    Set<Long> episodeIds = new HashSet<>();
    for (OpeningSoon o : opening) {
      weekdays.add(o.getWeekday());
      webtoonIds.add(o.getWebtoonId());
      episodeIds.add(o.getEpisodeId());
    }

    int weekdayKeys = warm("weekday-webtoons", weekdays, weekdayCache::get);
    int webtoonKeys = warm("webtoon-episodes", webtoonIds, webtoonEpisodesCache::get);
    int imageKeys = warm("episode-images", episodeIds, episodeImagesCache::get);
    Result result = new Result(episodeIds.size(), weekdayKeys, webtoonKeys, imageKeys);
    log.info(
        "캐시 미리 채우기: 공개 임박 회차 {}개, 요일 목록 {}개, 작품 회차 목록 {}개, 회차 이미지 {}개",
        result.episodes(),
        weekdayKeys,
        webtoonKeys,
        imageKeys);
    return result;
  }

  // 키 하나가 실패해도 나머지는 계속 채운다. 성공한 키 수를 지표로 센다
  private <K> int warm(String cacheName, Set<K> keys, Consumer<K> loader) {
    int done = 0;
    for (K key : keys) {
      try {
        loader.accept(key);
        done++;
      } catch (RuntimeException e) {
        log.warn("캐시 미리 채우기 실패: cache={}, key={}, 원인={}", cacheName, key, e.toString());
      }
    }
    if (done > 0) {
      meterRegistry.counter(METRIC, "cache", cacheName).increment(done);
    }
    return done;
  }
}
