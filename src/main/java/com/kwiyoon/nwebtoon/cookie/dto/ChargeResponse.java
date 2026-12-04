package com.kwiyoon.nwebtoon.cookie.dto;

/** 잔액은 넣지 않는다. 같은 멱등 키의 재요청이 항상 같은 응답을 받게 하기 위해서다. */
public record ChargeResponse(Long chargeId, int amount) {}
