-- 조회 성능용 인덱스. baseline 측정에서 대량 스캔하던 쿼리에 맞춘다.

-- 요일별 목록: 작품별 최근 공개 시각 (작품 = ?, 공개 시각 <= 지금 중 최댓값)
-- 작품 안에서 공개 시각 순으로 정렬돼 있어, 작품마다 끝 한 건만 읽으면 최댓값이 나온다
CREATE INDEX idx_episodes_webtoon_open_at ON episodes (webtoon_id, open_at);

-- 알림 스케줄러: 공개 시각이 지났고 아직 알림을 보내지 않은 회차 (10초마다)
-- 미발송 회차는 소수라 "발송 시각 없음"을 앞에 두면 그 소수만 읽는다
CREATE INDEX idx_episodes_notified_open_at ON episodes (notified_at, open_at);

-- 알림 스케줄러: 작품의 관심 등록자를 독자 번호 순으로 1,000명씩 (등록 시각 <= 공개 시각)
-- (작품, 독자) 순서라 정렬 없이 이어 읽고, 등록 시각까지 담아 테이블을 다시 보지 않는다
CREATE INDEX idx_subscriptions_webtoon_user_created ON subscriptions (webtoon_id, user_id, created_at);
-- FK를 걸 때 MySQL이 자동으로 만든 작품 칸 단독 인덱스(fk_subscriptions_webtoon)는, 작품 칸을 맨 앞에 둔
-- 위 인덱스가 생기는 순간 MySQL이 알아서 지운다 (FK는 새 인덱스로 유지). 관심 등록마다 고칠 인덱스가 하나 줄어든다
