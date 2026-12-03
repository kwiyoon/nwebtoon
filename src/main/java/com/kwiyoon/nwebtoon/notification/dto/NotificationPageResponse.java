package com.kwiyoon.nwebtoon.notification.dto;

import java.util.List;

/** 알림함 한 페이지. nextCursor를 다음 요청의 cursor로 보낸다. 다음 페이지가 없으면 null. */
public record NotificationPageResponse(
    List<NotificationItem> items, Long nextCursor, boolean hasNext) {}
