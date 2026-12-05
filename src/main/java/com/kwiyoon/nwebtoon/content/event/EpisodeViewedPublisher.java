package com.kwiyoon.nwebtoon.content.event;

/**
 * 회차 보기 사건을 내보내는 포트. 어떤 메시징으로 보낼지는 구현(어댑터)이 정하고, 회차 보기는 이 인터페이스만 안다.
 *
 * <p>약속: 보내기를 기다리지 않고, 실패해도 예외를 던지지 않는다. 받는 쪽에는 적어도 한 번 전달되며(중복 가능) 순서는 보장하지 않는다.
 */
public interface EpisodeViewedPublisher {

  void publish(EpisodeViewed event);
}
