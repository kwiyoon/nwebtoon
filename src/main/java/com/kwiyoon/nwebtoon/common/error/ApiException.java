package com.kwiyoon.nwebtoon.common.error;

import org.springframework.http.HttpStatus;

/** 응답 상태와 응답 본문을 함께 가진 예외. 공통 처리기가 그대로 응답으로 바꾼다. */
public class ApiException extends RuntimeException {

  private final HttpStatus status;
  private final Object body;

  public ApiException(HttpStatus status, String code, String message) {
    this(status, new ErrorResponse(code, message), message);
  }

  protected ApiException(HttpStatus status, Object body, String message) {
    super(message);
    this.status = status;
    this.body = body;
  }

  public HttpStatus status() {
    return status;
  }

  public Object body() {
    return body;
  }

  public static ApiException badRequest(String message) {
    return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
  }

  public static ApiException notFound(String code, String message) {
    return new ApiException(HttpStatus.NOT_FOUND, code, message);
  }
}
