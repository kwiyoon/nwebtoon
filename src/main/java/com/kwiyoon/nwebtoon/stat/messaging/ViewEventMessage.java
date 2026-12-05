package com.kwiyoon.nwebtoon.stat.messaging;

import java.time.Instant;
import java.util.Map;

/**
 * 조회수 집계가 이해하는 조회 사건의 모양. 보내는 쪽(회차 보기)의 클래스를 쓰지 않고 칸 이름으로만 읽는다. 필요한 칸만 읽고 모르는 칸은 무시하므로 보내는 쪽이 칸을
 * 추가해도 고칠 필요가 없다.
 */
public record ViewEventMessage(Instant occurredAt, long webtoonId) {

  static final String FIELD_OCCURRED_AT = "occurredAt";
  static final String FIELD_WEBTOON_ID = "webtoonId";

  /** 칸이 없거나 숫자가 아니면 IllegalArgumentException */
  public static ViewEventMessage from(Map<?, ?> fields) {
    Object occurredAt = fields.get(FIELD_OCCURRED_AT);
    Object webtoonId = fields.get(FIELD_WEBTOON_ID);
    if (occurredAt == null || webtoonId == null) {
      throw new IllegalArgumentException("조회 사건에 필요한 칸이 없음: " + fields.keySet());
    }
    return new ViewEventMessage(
        Instant.ofEpochMilli(Long.parseLong(occurredAt.toString())),
        Long.parseLong(webtoonId.toString()));
  }
}
