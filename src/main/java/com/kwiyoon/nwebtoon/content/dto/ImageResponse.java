package com.kwiyoon.nwebtoon.content.dto;

import com.kwiyoon.nwebtoon.content.domain.Image;

public record ImageResponse(String url, int width, int height) {

  public static ImageResponse from(Image image) {
    return new ImageResponse(image.getUrl(), image.getWidth(), image.getHeight());
  }
}
