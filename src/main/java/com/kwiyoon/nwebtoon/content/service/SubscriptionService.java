package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.dto.SubscriptionResponse;
import com.kwiyoon.nwebtoon.content.repository.SubscriptionRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관심작품 등록·취소. 이미 그 상태여도 같은 결과를 돌려준다 (멱등). */
@Service
@RequiredArgsConstructor
public class SubscriptionService {

  private final WebtoonRepository webtoonRepository;
  private final SubscriptionRepository subscriptionRepository;
  private final Clock clock;

  @Transactional
  public SubscriptionResponse subscribe(Long webtoonId, Long userId) {
    Webtoon webtoon = lockWebtoon(webtoonId);
    int inserted;
    try {
      inserted = subscriptionRepository.insertIfAbsent(userId, webtoonId, LocalDateTime.now(clock));
    } catch (DataIntegrityViolationException e) {
      // 작품은 위에서 확인했으므로 외래 키 위반은 없는 사용자다
      throw ApiException.notFound("USER_NOT_FOUND", "사용자를 찾을 수 없습니다");
    }
    if (inserted == 1) {
      webtoon.increaseSubscriberCount();
    }
    return new SubscriptionResponse(webtoonId, true, webtoon.getSubscriberCount());
  }

  @Transactional
  public SubscriptionResponse unsubscribe(Long webtoonId, Long userId) {
    Webtoon webtoon = lockWebtoon(webtoonId);
    if (subscriptionRepository.deleteOne(userId, webtoonId) == 1) {
      webtoon.decreaseSubscriberCount();
    }
    return new SubscriptionResponse(webtoonId, false, webtoon.getSubscriberCount());
  }

  /** 트랜잭션의 첫 쿼리로 작품 행 쓰기 락을 잡는다 (이유는 WebtoonRepository.findForUpdate). */
  private Webtoon lockWebtoon(Long webtoonId) {
    return webtoonRepository
        .findForUpdate(webtoonId)
        .orElseThrow(() -> ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다"));
  }
}
