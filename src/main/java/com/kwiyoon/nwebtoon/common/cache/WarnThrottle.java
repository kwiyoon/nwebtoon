package com.kwiyoon.nwebtoon.common.cache;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 같은 종류의 경고를 최소 간격마다 한 줄만 남기게 거른다. Redis가 죽으면 요청마다 같은 경고가 쏟아져 로그가 넘치므로(2분 동안 약 15,000줄) 쓴다. 지표는 이
 * 거름과 상관없이 호출한 쪽에서 매번 센다.
 */
public final class WarnThrottle {

  private final long intervalNanos;
  private final AtomicLong lastNanos;

  public WarnThrottle(long intervalNanos) {
    this.intervalNanos = intervalNanos;
    // 첫 호출은 항상 통과하도록 간격만큼 과거로 둔다
    this.lastNanos = new AtomicLong(System.nanoTime() - intervalNanos);
  }

  /** 이번에 경고를 남겨도 되면 true */
  public boolean tryAcquire() {
    long now = System.nanoTime();
    long last = lastNanos.get();
    return now - last >= intervalNanos && lastNanos.compareAndSet(last, now);
  }
}
