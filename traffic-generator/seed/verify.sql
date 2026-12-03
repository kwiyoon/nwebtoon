-- 적재 후 검증. "violations" 줄은 모두 0이어야 하고, 건수는 목표에 가까워야 한다.
-- 사용: docker exec -i -e MYSQL_PWD=... <컨테이너> mysql -uroot <DB> < verify.sql

SELECT 'rows' AS check_name, 'users' AS item, COUNT(*) AS value FROM users
UNION ALL SELECT 'rows', 'webtoons', COUNT(*) FROM webtoons
UNION ALL SELECT 'rows', 'episodes', COUNT(*) FROM episodes
UNION ALL SELECT 'rows', 'episode_images', COUNT(*) FROM episode_images
UNION ALL SELECT 'rows', 'subscriptions', COUNT(*) FROM subscriptions
UNION ALL SELECT 'rows', 'notifications', COUNT(*) FROM notifications
UNION ALL SELECT 'rows', 'episode_passes', COUNT(*) FROM episode_passes
UNION ALL SELECT 'rows', 'cookie_wallets', COUNT(*) FROM cookie_wallets
UNION ALL SELECT 'rows', 'cookie_histories', COUNT(*) FROM cookie_histories
UNION ALL SELECT 'top work subscribers', 'max', MAX(c) FROM (SELECT COUNT(*) c FROM subscriptions GROUP BY webtoon_id) t
UNION ALL SELECT 'avg images per episode', 'avg', ROUND(COUNT(*) / (SELECT COUNT(*) FROM episodes), 1) FROM episode_images
UNION ALL SELECT 'reserved episodes (notified_at NULL)', 'count', COUNT(*) FROM episodes WHERE notified_at IS NULL;

SELECT 'works per weekday' AS check_name, weekday AS item, COUNT(*) AS value FROM webtoons GROUP BY weekday ORDER BY FIELD(weekday,'MON','TUE','WED','THU','FRI','SAT','SUN');

-- 지갑 잔액 = 내역 합계, 잔액은 0 이상
SELECT 'violations: wallet balance != history sum' AS check_name, COUNT(*) AS value FROM cookie_wallets w
  LEFT JOIN (SELECT user_id, SUM(amount) s
             FROM cookie_histories GROUP BY user_id) h ON h.user_id = w.user_id
  WHERE w.balance <> COALESCE(h.s, 0) OR w.balance < 0;
SELECT 'violations: history without wallet' AS check_name, COUNT(*) AS value FROM cookie_histories h
  LEFT JOIN cookie_wallets w ON w.user_id = h.user_id WHERE w.user_id IS NULL;
-- 충전은 +수량, 사용은 -수량(부호 포함 저장). 충전에는 중복 방지 키, 사용에는 회차
SELECT 'violations: bad cookie history rows' AS check_name, COUNT(*) AS value FROM cookie_histories
  WHERE (type = 'CHARGE' AND (amount < 1 OR idempotency_key IS NULL OR episode_id IS NOT NULL))
     OR (type = 'USE' AND (amount > -1 OR idempotency_key IS NOT NULL OR episode_id IS NULL));
-- 사용 내역마다 열람권이 있고, 열람권마다 사용 내역이 있음
SELECT 'violations: use without pass' AS check_name, COUNT(*) AS value FROM cookie_histories h
  LEFT JOIN episode_passes p ON p.user_id = h.user_id AND p.episode_id = h.episode_id
  WHERE h.type = 'USE' AND p.id IS NULL;
SELECT 'violations: pass without use' AS check_name, COUNT(*) AS value FROM episode_passes p
  LEFT JOIN cookie_histories h ON h.user_id = p.user_id AND h.episode_id = p.episode_id AND h.type = 'USE'
  WHERE h.id IS NULL;
-- 열람권은 공개된 유료 회차에만, 무료 전환 전에 구매한 것만
SELECT 'violations: bad pass' AS check_name, COUNT(*) AS value FROM episode_passes p
  JOIN episodes e ON e.id = p.episode_id
  WHERE e.price = 0 OR e.notified_at IS NULL OR p.purchased_at < e.open_at OR p.purchased_at >= e.free_at;

-- 이미지 순서는 1부터 끊김 없이, 회차당 1~200장
SELECT 'violations: image seq not contiguous / out of range' AS check_name, COUNT(*) AS value FROM (
  SELECT episode_id FROM episode_images GROUP BY episode_id
  HAVING MIN(seq) <> 1 OR MAX(seq) <> COUNT(*) OR COUNT(*) > 200) t;
SELECT 'violations: episode without image' AS check_name, COUNT(*) AS value FROM episodes e
  LEFT JOIN episode_images i ON i.episode_id = e.id WHERE i.id IS NULL;

-- 회차: 무료 전환 시각 규칙, 작가
SELECT 'violations: free_at before open_at' AS check_name, COUNT(*) AS value FROM episodes WHERE free_at < open_at
  OR (price > 0 AND free_at <= open_at) OR (price = 0 AND free_at <> open_at);
SELECT 'violations: authors' AS check_name, COUNT(*) AS value FROM webtoons w
  LEFT JOIN users u ON u.id = w.author_id WHERE u.id IS NULL OR u.role <> 'AUTHOR';

-- 알림은 공개된 회차에만, 공개 시각 이후에, 공개 전에 관심 등록한 독자에게만
SELECT 'violations: bad notification' AS check_name, COUNT(*) AS value FROM notifications n
  JOIN episodes e ON e.id = n.episode_id
  LEFT JOIN subscriptions s ON s.user_id = n.user_id AND s.webtoon_id = e.webtoon_id
  WHERE e.notified_at IS NULL OR n.created_at < e.open_at OR s.id IS NULL OR s.created_at >= e.open_at;

-- 번호로만 참조하는 값이 가리키는 대상이 있는지
SELECT 'violations: dangling references' AS check_name,
  (SELECT COUNT(*) FROM subscriptions s LEFT JOIN users u ON u.id = s.user_id LEFT JOIN webtoons w ON w.id = s.webtoon_id WHERE u.id IS NULL OR w.id IS NULL)
  + (SELECT COUNT(*) FROM notifications n LEFT JOIN users u ON u.id = n.user_id LEFT JOIN episodes e ON e.id = n.episode_id WHERE u.id IS NULL OR e.id IS NULL)
  + (SELECT COUNT(*) FROM episode_passes p LEFT JOIN users u ON u.id = p.user_id LEFT JOIN episodes e ON e.id = p.episode_id WHERE u.id IS NULL OR e.id IS NULL)
  AS value;

-- 외래 키 대상 확인: 자식 값에 맞는 부모 행이 없는 건수 (모두 0이어야 함)
SELECT 'violations: orphan webtoons.author_id' AS check_name, COUNT(*) AS value FROM webtoons c
  LEFT JOIN users p ON p.id = c.author_id WHERE p.id IS NULL;
SELECT 'violations: orphan episodes.webtoon_id' AS check_name, COUNT(*) AS value FROM episodes c
  LEFT JOIN webtoons p ON p.id = c.webtoon_id WHERE p.id IS NULL;
SELECT 'violations: orphan episode_images.episode_id' AS check_name, COUNT(*) AS value FROM episode_images c
  LEFT JOIN episodes p ON p.id = c.episode_id WHERE p.id IS NULL;
SELECT 'violations: orphan subscriptions.user_id' AS check_name, COUNT(*) AS value FROM subscriptions c
  LEFT JOIN users p ON p.id = c.user_id WHERE p.id IS NULL;
SELECT 'violations: orphan subscriptions.webtoon_id' AS check_name, COUNT(*) AS value FROM subscriptions c
  LEFT JOIN webtoons p ON p.id = c.webtoon_id WHERE p.id IS NULL;
SELECT 'violations: orphan episode_passes.user_id' AS check_name, COUNT(*) AS value FROM episode_passes c
  LEFT JOIN users p ON p.id = c.user_id WHERE p.id IS NULL;
SELECT 'violations: orphan episode_passes.episode_id' AS check_name, COUNT(*) AS value FROM episode_passes c
  LEFT JOIN episodes p ON p.id = c.episode_id WHERE p.id IS NULL;
SELECT 'violations: orphan notifications.user_id' AS check_name, COUNT(*) AS value FROM notifications c
  LEFT JOIN users p ON p.id = c.user_id WHERE p.id IS NULL;
SELECT 'violations: orphan notifications.episode_id' AS check_name, COUNT(*) AS value FROM notifications c
  LEFT JOIN episodes p ON p.id = c.episode_id WHERE p.id IS NULL;
SELECT 'violations: orphan cookie_wallets.user_id' AS check_name, COUNT(*) AS value FROM cookie_wallets c
  LEFT JOIN users p ON p.id = c.user_id WHERE p.id IS NULL;
SELECT 'violations: orphan cookie_histories.user_id' AS check_name, COUNT(*) AS value FROM cookie_histories c
  LEFT JOIN users p ON p.id = c.user_id WHERE p.id IS NULL;
SELECT 'violations: orphan cookie_histories.episode_id' AS check_name, COUNT(*) AS value FROM cookie_histories c
  LEFT JOIN episodes p ON p.id = c.episode_id WHERE p.id IS NULL AND c.episode_id IS NOT NULL;

-- 기준 시각 2026-12-03 12:00:00 (manifest.json 참고): 공개된 회차는 알림 발송 시각이 채워져 있고, 미공개 회차는 아직 공개되지 않아야 함
SELECT 'violations: released but notified_at NULL' AS check_name, COUNT(*) AS value FROM episodes
  WHERE open_at <= '2026-12-03 12:00:00' AND notified_at IS NULL;
SELECT 'violations: reserved but already released' AS check_name, COUNT(*) AS value FROM episodes
  WHERE open_at > '2026-12-03 12:00:00' AND notified_at IS NOT NULL;

-- 사용자와 지갑은 1:1 (지갑 없는 사용자 0, 사용자 없는 지갑 0)
SELECT 'violations: user without wallet' AS check_name, COUNT(*) AS value FROM users u
  LEFT JOIN cookie_wallets w ON w.user_id = u.id WHERE w.user_id IS NULL;
SELECT 'violations: wallet without user' AS check_name, COUNT(*) AS value FROM cookie_wallets w
  LEFT JOIN users u ON u.id = w.user_id WHERE u.id IS NULL;

-- 충전 중복 방지 키는 소문자 UUID 표준 표기
SELECT 'violations: idempotency key format' AS check_name, COUNT(*) AS value FROM cookie_histories
  WHERE type = 'CHARGE' AND (idempotency_key NOT REGEXP '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
     OR BINARY idempotency_key <> LOWER(idempotency_key));
-- 사용 내역의 수량은 회차 가격과 같고, 시각은 열람권 발급 시각과 같음 (차감과 발급이 함께 일어난 것처럼)
SELECT 'violations: use amount or time differs from pass' AS check_name, COUNT(*) AS value FROM cookie_histories h
  JOIN episodes e ON e.id = h.episode_id
  JOIN episode_passes p ON p.user_id = h.user_id AND p.episode_id = h.episode_id
  WHERE h.type = 'USE' AND (h.amount <> -e.price OR h.created_at <> p.purchased_at);
-- 외래 키: 영역 안 2개 + 영역 간 10개 = 12개 (스키마 마이그레이션 V2 적용 후). 0이 아니면 빠지거나 남는 외래 키가 있다
-- 적재 직후(기본 구조만 있는 상태)에는 load.sh가 @fk_expected를 2로 지정해 이 검사를 돌린다
SELECT 'violations: foreign key count (expected 12)' AS check_name, ABS(COUNT(*) - COALESCE(@fk_expected, 12)) AS value FROM information_schema.referential_constraints
  WHERE constraint_schema = DATABASE();
-- 시각은 Asia/Seoul(+09:00) 기준
SELECT 'violations: time zone not +09:00' AS check_name, (@@global.time_zone <> '+09:00') + (@@session.time_zone <> '+09:00') AS value;

-- 쿠키 내역을 (created_at, id) 순서로 쌓은 잔액이 어느 시점에도 0 아래로 내려가지 않아야 함 (위반 = 음수 구간이 있는 사용자 수)
SELECT 'violations: negative running balance users' AS check_name, COUNT(*) AS value FROM (
  SELECT user_id FROM (
    SELECT user_id, SUM(amount) OVER (PARTITION BY user_id ORDER BY created_at, id) AS running
    FROM cookie_histories) r
  GROUP BY user_id HAVING MIN(running) < 0) t;

-- 건수 검사 (목표: 작품 1,000 / 회차 100,000 / 이미지 3,000,000 / 사용자 1,000,000 / 관심작품 3,000,000 / 최상위 작품 300,000). 위반 = 허용 범위 밖이면 1
SELECT 'violations: image total outside 3,000,000 +-2%' AS check_name, (COUNT(*) NOT BETWEEN 2940000 AND 3060000) AS value FROM episode_images;
SELECT 'violations: count out of range (users/webtoons/episodes/subscriptions/top work)' AS check_name,
  (SELECT COUNT(*) NOT BETWEEN 990000 AND 1010000 FROM users)
  + (SELECT COUNT(*) <> 1000 FROM webtoons)
  + (SELECT COUNT(*) NOT BETWEEN 99000 AND 101000 FROM episodes)
  + (SELECT COUNT(*) NOT BETWEEN 2970000 AND 3030000 FROM subscriptions)
  + (SELECT MAX(c) NOT BETWEEN 270000 AND 330000 FROM (SELECT COUNT(*) c FROM subscriptions GROUP BY webtoon_id) t)
  AS value;
