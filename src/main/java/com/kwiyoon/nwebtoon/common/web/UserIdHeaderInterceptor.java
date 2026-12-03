package com.kwiyoon.nwebtoon.common.web;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 모든 API 요청의 X-User-Id 헤더를 검사한다. 없거나 양의 정수가 아니면 400.
 *
 * <p>검사는 여기서 모든 API에 일괄로 하고, 사용자 번호가 필요한 메서드만 {@link CurrentUserId}로 받는다. 메서드에 붙이는 것을 잊어도 검사는 빠지지
 * 않는다.
 */
public class UserIdHeaderInterceptor implements HandlerInterceptor {

  public static final String HEADER = "X-User-Id";

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    parse(request.getHeader(HEADER));
    return true;
  }

  /** 헤더 값을 사용자 번호로 바꾼다. 없거나 양의 정수가 아니면 400. */
  static Long parse(String value) {
    try {
      long userId = Long.parseLong(value == null ? "" : value.trim());
      if (userId > 0) {
        return userId;
      }
    } catch (NumberFormatException ignored) {
      // 아래에서 400으로 응답
    }
    throw new ApiException(
        HttpStatus.BAD_REQUEST, "USER_ID_REQUIRED", HEADER + " 헤더에 사용자 번호가 필요합니다");
  }
}
