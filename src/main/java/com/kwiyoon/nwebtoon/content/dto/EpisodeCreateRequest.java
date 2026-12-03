package com.kwiyoon.nwebtoon.content.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

/** 형식 검사는 여기서, 공개·무료 전환 시각과 가격의 관계는 회차 도메인에서 검사한다. */
public record EpisodeCreateRequest(
    @NotNull @Min(1) Integer episodeNo,
    @NotBlank @Size(max = 100) String title,
    @NotNull @Valid ImageRequest thumbnail,
    @NotNull @Size(min = 1, max = 200) List<@NotNull @Valid ImageRequest> images,
    @NotNull OffsetDateTime openAt,
    @NotNull OffsetDateTime freeAt,
    @NotNull @Min(0) Integer price) {}
