package com.kwiyoon.nwebtoon.content.dto;

import com.kwiyoon.nwebtoon.content.domain.Image;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 이미 업로드된 이미지의 URL과 크기. */
public record ImageRequest(
    @NotBlank @Size(max = 500) String url,
    @NotNull @Min(1) Integer width,
    @NotNull @Min(1) Integer height) {

  public Image toImage() {
    return new Image(url, width, height);
  }
}
