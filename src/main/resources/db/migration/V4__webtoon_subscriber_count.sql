-- 작품의 관심 등록자 수. 요청마다 관심 행을 세지 않고 이 칸을 읽는다
-- 관심 등록·취소 때 실제로 넣거나 지운 경우에만 같은 트랜잭션에서 ±1 한다
ALTER TABLE webtoons ADD COLUMN subscriber_count BIGINT NOT NULL DEFAULT 0;

-- 기존 관심 행 수로 한 번 채운다
UPDATE webtoons w
JOIN (SELECT webtoon_id, COUNT(*) AS cnt FROM subscriptions GROUP BY webtoon_id) s
  ON s.webtoon_id = w.id
SET w.subscriber_count = s.cnt;
