package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.content.domain.Subscription;
import com.kwiyoon.nwebtoon.content.dto.SubscriptionResponse;
import com.kwiyoon.nwebtoon.content.repository.SubscriptionRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관심작품 등록·취소. 이미 그 상태여도 같은 결과를 돌려준다 (멱등). */
@Service
@RequiredArgsConstructor
@Transactional
public class SubscriptionService {

  private final WebtoonRepository webtoonRepository;
  private final SubscriptionRepository subscriptionRepository;

  public SubscriptionResponse subscribe(Long webtoonId, Long userId) {
    requireWebtoon(webtoonId);
    if (!subscriptionRepository.existsByUserIdAndWebtoonId(userId, webtoonId)) {
      try {
        subscriptionRepository.saveAndFlush(new Subscription(userId, webtoonId));
      } catch (DataIntegrityViolationException e) {
        // 같은 독자의 동시 등록: (독자, 작품) 고유 제약이 두 번째를 막는다. 이미 등록된 상태로 본다
      }
    }
    return new SubscriptionResponse(
        webtoonId, true, subscriptionRepository.countByWebtoonId(webtoonId));
  }

  public SubscriptionResponse unsubscribe(Long webtoonId, Long userId) {
    requireWebtoon(webtoonId);
    subscriptionRepository.deleteByUserIdAndWebtoonId(userId, webtoonId);
    return new SubscriptionResponse(
        webtoonId, false, subscriptionRepository.countByWebtoonId(webtoonId));
  }

  private void requireWebtoon(Long webtoonId) {
    if (!webtoonRepository.existsById(webtoonId)) {
      throw ApiException.notFound("WEBTOON_NOT_FOUND", "작품을 찾을 수 없습니다");
    }
  }
}
