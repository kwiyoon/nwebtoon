package com.kwiyoon.nwebtoon.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 회차를 이루는 이미지 한 장. 세로로 이어 보이는 순서를 가진다. */
@Entity
@Table(
    name = "episode_images",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_episode_images_episode_seq",
            columnNames = {"episode_id", "seq"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodeImage {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "episode_id", nullable = false)
  private Episode episode;

  // 회차 안에서 보이는 순서. 1부터 연속
  @Column(nullable = false)
  private int seq;

  @Embedded private Image image;

  EpisodeImage(Episode episode, int seq, Image image) {
    this.episode = episode;
    this.seq = seq;
    this.image = image;
  }
}
