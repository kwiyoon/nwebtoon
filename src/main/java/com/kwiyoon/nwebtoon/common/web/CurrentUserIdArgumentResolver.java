package com.kwiyoon.nwebtoon.common.web;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** {@link CurrentUserId}가 붙은 인자에 X-User-Id 헤더의 사용자 번호를 넣는다. 검사는 인터셉터가 먼저 한다. */
public class CurrentUserIdArgumentResolver implements HandlerMethodArgumentResolver {

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.hasParameterAnnotation(CurrentUserId.class)
        && parameter.getParameterType().equals(Long.class);
  }

  @Override
  public Long resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    return UserIdHeaderInterceptor.parse(webRequest.getHeader(UserIdHeaderInterceptor.HEADER));
  }
}
