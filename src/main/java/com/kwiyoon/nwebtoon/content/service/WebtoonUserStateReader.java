package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.content.repository.EpisodePassRepository;
import com.kwiyoon.nwebtoon.content.repository.SubscriptionRepository;
import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 캐시에 담지 않는 값(관심 등록자 수, 내 관심 여부, 내 열람권)을 한 번의 읽기 트랜잭션으로 읽는다. */
@Service
@RequiredArgsConstructor
public class WebtoonUserStateReader {

  private final WebtoonRepository webtoonRepository;
  private final SubscriptionRepository subscriptionRepository;
  private final EpisodePassRepository episodePassRepository;

  public record UserState(
      long subscriberCount, boolean subscribedByMe, Set<Long> ownedEpisodeIds) {}

  @Transactional(readOnly = true)
  public UserState read(Long webtoonId, Long userId, Collection<Long> episodeIds) {
    Long subscriberCount = webtoonRepository.findSubscriberCount(webtoonId);
    boolean subscribed = subscriptionRepository.existsByUserIdAndWebtoonId(userId, webtoonId);
    Set<Long> owned =
        episodeIds.isEmpty()
            ? Set.of()
            : episodePassRepository.findOwnedEpisodeIds(userId, episodeIds);
    return new UserState(subscriberCount == null ? 0 : subscriberCount, subscribed, owned);
  }
}
