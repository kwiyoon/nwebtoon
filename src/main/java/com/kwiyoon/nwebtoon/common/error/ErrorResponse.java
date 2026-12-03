package com.kwiyoon.nwebtoon.common.error;

/** 공통 오류 응답. 상황별 추가 필드가 필요하면 별도 응답 객체를 쓴다. */
public record ErrorResponse(String code, String message) {}
