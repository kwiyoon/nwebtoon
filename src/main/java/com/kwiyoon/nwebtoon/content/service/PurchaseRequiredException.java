package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.dto.PurchaseRequiredResponse;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;

/** 유료 구간 회차를 열람권 없이 보려 할 때. 가격과 무료 전환 시각을 함께 알려 준다. */
public class PurchaseRequiredException extends ApiException {

  public static final String CODE = "PURCHASE_REQUIRED";

  public PurchaseRequiredException(Long webtoonId, int episodeNo, int price, LocalDateTime freeAt) {
    super(
        HttpStatus.FORBIDDEN,
        new PurchaseRequiredResponse(
            CODE, "구매가 필요한 회차입니다", webtoonId, episodeNo, price, KstTime.toOffset(freeAt)),
        "구매가 필요한 회차입니다");
  }
}
