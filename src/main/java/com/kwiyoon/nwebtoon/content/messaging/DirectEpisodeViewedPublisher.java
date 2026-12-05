package com.kwiyoon.nwebtoon.content.messaging;

import com.kwiyoon.nwebtoon.common.time.TimeConfig;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.content.event.EpisodeViewedPublisher;
import com.kwiyoon.nwebtoon.stat.service.ViewCountService;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 메시징 없이 요청 안에서 바로 DB에 +1 하는 어댑터. 쓰기가 실패하면 회차 보기도 실패한다. */
@Component
@RequiredArgsConstructor
public class DirectEpisodeViewedPublisher implements EpisodeViewedPublisher {

  private final ViewCountService viewCountService;

  @Override
  public void publish(EpisodeViewed event) {
    viewCountService.add(
        LocalDate.ofInstant(event.occurredAt(), TimeConfig.ZONE), event.webtoonId(), 1);
  }
}
