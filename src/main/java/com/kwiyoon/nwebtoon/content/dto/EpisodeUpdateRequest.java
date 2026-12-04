package com.kwiyoon.nwebtoon.content.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

/** 보낸 항목만 바꾼다. 공개 시각·무료 전환 시각·가격은 공개 전 회차만 바꿀 수 있다 (도메인에서 검사). */
public record EpisodeUpdateRequest(
    // 보냈다면 공백만 있는 제목은 안 된다
    @Pattern(regexp = ".*\\S.*") @Size(max = 100) String title,
    @Valid ImageRequest thumbnail,
    @Size(min = 1, max = 200) List<@NotNull @Valid ImageRequest> images,
    OffsetDateTime openAt,
    OffsetDateTime freeAt,
    @Min(0) Integer price) {

  public boolean changesSchedule() {
    return openAt != null || freeAt != null || price != null;
  }
}
