package com.kwiyoon.nwebtoon.content.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.kwiyoon.nwebtoon.content.event.EpisodeViewed;
import com.kwiyoon.nwebtoon.stat.messaging.ViewEventMessage;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 보내는 쪽(회차 보기)과 받는 쪽(조회수 집계)은 각자 DTO를 두고 칸 이름으로만 약속한다. 두 쪽이 어긋나면 이 테스트가 잡는다. */
class EpisodeViewedContractTest {

  @Test
  @DisplayName("[#21-AC8] 보내는 쪽이 붙인 칸을 받는 쪽 DTO가 그대로 읽는다")
  void receiverReadsWhatSenderWrites() {
    var sent = new EpisodeViewed("e-1", Instant.parse("2027-02-01T14:59:59.999Z"), 101L);

    var received = ViewEventMessage.from(RedisStreamEpisodeViewedPublisher.toFields(sent));

    assertThat(received.occurredAt()).isEqualTo(sent.occurredAt());
    assertThat(received.webtoonId()).isEqualTo(sent.webtoonId());
  }

  @Test
  @DisplayName("[#21-AC8] 보내는 쪽이 칸을 추가해도 받는 쪽은 모르는 칸을 무시하고 읽는다")
  void receiverIgnoresUnknownFields() {
    Map<String, String> fields =
        new HashMap<>(
            RedisStreamEpisodeViewedPublisher.toFields(
                new EpisodeViewed("e-2", Instant.parse("2027-02-01T00:00:00Z"), 102L)));
    fields.put("episodeNo", "3");

    assertThat(ViewEventMessage.from(fields).webtoonId()).isEqualTo(102L);
  }
}
