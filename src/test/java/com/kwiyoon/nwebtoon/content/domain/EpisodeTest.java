package com.kwiyoon.nwebtoon.content.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EpisodeTest {

  private static List<Image> images(int count) {
    return IntStream.rangeClosed(1, count).mapToObj(i -> new Image("img" + i, 1, 1)).toList();
  }

  private static Episode episodeWith(List<Image> images) {
    return new Episode(
        new Webtoon(1L, "title", null, Weekday.MON, new Image("t", 1, 1)),
        1,
        "1화",
        new Image("t", 1, 1),
        LocalDateTime.now(),
        LocalDateTime.now(),
        0,
        images);
  }

  @Test
  @DisplayName("[#3-AC6] 이미지 순서는 전달 순서대로 1부터 연속이다")
  void replaceImagesKeepsOrderFromOne() {
    Episode episode = episodeWith(images(2));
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
    Episode episode = episodeWith(images(1));

    assertThatThrownBy(() -> episode.getImages().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  @DisplayName("[#3-AC6] 이미지는 1~200장이어야 한다")
  void imageCountMustBeOneToTwoHundred() {
    assertThatThrownBy(() -> episodeWith(Collections.emptyList()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> episodeWith(images(201))).isInstanceOf(IllegalArgumentException.class);
    assertThat(episodeWith(images(200)).getImages()).hasSize(200);
  }

  @Test
  @DisplayName("[#3-AC6] 잘못된 장수로 교체하면 기존 이미지가 그대로 남는다")
  void invalidReplaceKeepsExistingImages() {
    Episode episode = episodeWith(images(3));

    assertThatThrownBy(() -> episode.replaceImages(Collections.emptyList()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> episode.replaceImages(images(201)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(episode.getImages()).hasSize(3);
  }

  @Test
  @DisplayName("[#3-AC6] 빈 이미지가 섞인 목록으로 교체하면 거부되고 기존 이미지가 그대로 남는다")
  void nullImageIsRejectedAndExistingKept() {
    Episode episode = episodeWith(images(3));
    List<Image> withNull = new java.util.ArrayList<>();
    withNull.add(null);

    assertThatThrownBy(() -> episode.replaceImages(withNull))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(episode.getImages()).hasSize(3);
    assertThat(episode.getImages()).extracting(EpisodeImage::getSeq).containsExactly(1, 2, 3);
  }
}
