package com.kwiyoon.nwebtoon.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 이미지 메타데이터만 저장한다. 파일은 외부 저장소에 있고, URL은 한 번 발급되면 바뀌지 않는다. */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Image {

  @Column(nullable = false, length = 500)
  private String url;

  @Column(nullable = false)
  private int width;

  @Column(nullable = false)
  private int height;

  public Image(String url, int width, int height) {
    this.url = url;
    this.width = width;
    this.height = height;
  }
}
