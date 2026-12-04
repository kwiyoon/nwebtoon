package com.kwiyoon.nwebtoon.common.cache;

/** 불러오기를 일으킨 쪽. 요청이 직접 불러오는 것과 앞단이 뒤에서 갱신하는 것을 지표에서 가르는 데 쓴다. */
public enum LoadPath {
  REQUEST("request"),
  REFRESH("refresh");

  private final String tag;

  LoadPath(String tag) {
    this.tag = tag;
  }

  public String tag() {
    return tag;
  }
}
