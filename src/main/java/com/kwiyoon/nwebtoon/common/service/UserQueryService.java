package com.kwiyoon.nwebtoon.common.service;

import com.kwiyoon.nwebtoon.common.dto.UserName;
import com.kwiyoon.nwebtoon.common.repository.UserRepository;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 다른 패키지가 사용자 정보를 얻는 통로. 사용자 엔티티는 밖으로 내보내지 않는다. */
@Service
@RequiredArgsConstructor
public class UserQueryService {

  private final UserRepository userRepository;

  /** 사용자 번호 → 이름. 여러 명을 한 번에 조회한다. */
  @Transactional(readOnly = true)
  public Map<Long, String> findNames(Collection<Long> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    return userRepository.findNames(userIds).stream()
        .collect(Collectors.toMap(UserName::userId, UserName::name));
  }
}
