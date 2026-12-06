package com.kwiyoon.nwebtoon.stat.port;

import java.util.List;

/**
 * 조회수 행을 미리 만들 작품 번호 목록을 주는 포트. 작품 정보는 작품 쪽이 가지고 있으므로 작품 쪽이 구현하고, 조회수 쪽은 작품 쪽 코드를 모른다. 서버를 나누면 구현만
 * 작품 API 호출로 바꾼다.
 */
public interface WebtoonIdSource {

  List<Long> allWebtoonIds();
}
