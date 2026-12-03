package com.kwiyoon.nwebtoon.cookie.dto;

import java.util.List;

/** 현재 잔액과 내역 한 페이지. nextCursor를 다음 요청의 cursor로 보낸다. 다음 페이지가 없으면 null. */
public record CookieBalanceResponse(
    int balance, List<CookieHistoryItem> histories, Long nextCursor, boolean hasNext) {}
