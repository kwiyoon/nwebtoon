package com.kwiyoon.nwebtoon.common.cache;

/** 미리 채우는 중 Redis 호출이 실패했을 때 올린다. 요청 경로와 달리 DB로 대신하지 않고 호출한 쪽이 이번 실행을 멈추게 한다. */
public class CacheUnavailableException extends RuntimeException {

  public CacheUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
