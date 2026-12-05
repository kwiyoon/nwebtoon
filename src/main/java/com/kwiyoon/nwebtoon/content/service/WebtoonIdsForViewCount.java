package com.kwiyoon.nwebtoon.content.service;

import com.kwiyoon.nwebtoon.content.repository.WebtoonRepository;
import com.kwiyoon.nwebtoon.stat.port.WebtoonIdSource;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 조회수 쪽이 행을 미리 만들 수 있게 작품 번호 목록을 준다. */
@Service
@RequiredArgsConstructor
public class WebtoonIdsForViewCount implements WebtoonIdSource {

  private final WebtoonRepository webtoonRepository;

  @Override
  @Transactional(readOnly = true)
  public List<Long> allWebtoonIds() {
    return webtoonRepository.findAllIds();
  }
}
