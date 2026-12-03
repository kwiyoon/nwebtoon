package com.kwiyoon.nwebtoon.cookie.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ChargeRequest(@NotNull @Min(1) Integer amount) {}
