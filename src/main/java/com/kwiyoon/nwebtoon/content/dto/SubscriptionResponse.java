package com.kwiyoon.nwebtoon.content.dto;

public record SubscriptionResponse(Long webtoonId, boolean subscribed, long subscriberCount) {}
