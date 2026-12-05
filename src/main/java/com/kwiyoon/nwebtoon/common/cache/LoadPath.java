package com.kwiyoon.nwebtoon.common.cache;

/**
 * 불러오기를 일으킨 쪽. 요청이 직접 불러오는 것, 앞단이 뒤에서 갱신하는 것, 미리 채우기를 지표에서 가르는 데 쓴다.
 *
 * <p>미리 채우기는 독자 요청이 아니므로 적중률에 섞이지 않게 path=warmup으로 따로 센다. WARMUP은 Redis에 있으면 그대로 두고, WARMUP_FORCE는
 * 있어도 DB에서 다시 읽어 만료 시간을 새로 준다.
 */
public enum LoadPath {
  REQUEST("request", false, false),
  REFRESH("refresh", false, false),
  WARMUP("warmup", true, false),
  WARMUP_FORCE("warmup", true, true);

  private final String tag;
  private final boolean warmup;
  private final boolean force;

  LoadPath(String tag, boolean warmup, boolean force) {
    this.tag = tag;
    this.warmup = warmup;
    this.force = force;
  }

  public String tag() {
    return tag;
  }

  /** 미리 채우기 경로인지. Redis 오류를 DB로 감싸지 않고 호출한 쪽에 알린다. */
  public boolean warmup() {
    return warmup;
  }

  /** Redis에 값이 있어도 건너뛰고 DB에서 다시 읽어 새 만료 시간으로 담는지. */
  public boolean force() {
    return force;
  }
}
