package com.kwiyoon.nwebtoon.content.messaging;

import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewedPublisher;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 메시징 없이 요청 안에서 바로 DB에 +1 하는 어댑터 (스트림을 끈 경우). 스트림 전후를 같은 빌드로 비교하거나, Redis 없이 도는 테스트에서 쓴다. 이 어댑터만 쓰기
 * 실패가 회차 보기 실패로 이어진다.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "nwebtoon.view-count.stream.enabled", havingValue = "false")
public class DirectEpisodeViewedPublisher implements EpisodeViewedPublisher {

  private final ViewCountService viewCountService;

  @Override
  public void publish(EpisodeViewed event) {
    viewCountService.add(
        LocalDate.ofInstant(event.occurredAt(), TimeConfig.ZONE), event.webtoonId(), 1);
  }
}
