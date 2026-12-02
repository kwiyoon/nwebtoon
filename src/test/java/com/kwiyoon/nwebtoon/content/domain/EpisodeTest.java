package com.kwiyoon.nwebtoon.content.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EpisodeTest {

  private final Episode episode =
      new Episode(
          new Webtoon(1L, "title", null, Weekday.MON, new Image("t", 1, 1)),
          1,
          "1화",
          new Image("t", 1, 1),
          LocalDateTime.now(),
          LocalDateTime.now(),
          0);

  @Test
  @DisplayName("[#3-AC6] 이미지 순서는 전달 순서대로 1부터 연속이다")
  void replaceImagesKeepsOrderFromOne() {
    episode.replaceImages(List.of(new Image("a", 1, 1), new Image("b", 1, 1)));
    episode.replaceImages(
        List.of(new Image("c", 1, 1), new Image("d", 1, 1), new Image("e", 1, 1)));

    assertThat(episode.getImages()).extracting(EpisodeImage::getSeq).containsExactly(1, 2, 3);
    assertThat(episode.getImages())
        .extracting(image -> image.getImage().getUrl())
        .containsExactly("c", "d", "e");
  }

  @Test
  @DisplayName("[#3-AC6] 이미지 목록은 밖에서 직접 고칠 수 없다")
  void imagesAreReadOnly() {
    episode.replaceImages(List.of(new Image("a", 1, 1)));

    assertThatThrownBy(() -> episode.getImages().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
