package com.kwiyoon.nwebtoon.cookie.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** 충전 1회 수량은 1 ~ 1,000,000. */
public record ChargeRequest(@NotNull @Min(1) @Max(1_000_000) Integer amount) {}
