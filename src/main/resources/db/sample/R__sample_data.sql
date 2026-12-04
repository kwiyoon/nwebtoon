-- 샘플 데이터 (local·test 프로필에서만 Flyway가 실행). 내용이 바뀌면 다시 실행되며, 중복 삽입은 무시한다
-- 개발용 소량 샘플 데이터. local·test 프로필에서만 적재된다. 다시 실행해도 새로 들어가는 것은 없다.
-- 부하 테스트용 대량 시드 데이터는 따로 만든다.
-- 시각은 처음 적재한 시점(NOW()) 기준이다. 이후 재시작해도 처음 시각이 유지된다.
-- "5화가 내일 공개" 상황을 다시 만들려면 개발 DB를 초기화한다 (docker compose down -v).

-- 사용자: 9001, 9002 작가 / 2001, 2002 독자
INSERT IGNORE INTO users (id, name, role, created_at) VALUES
  (9001, '한서', 'AUTHOR', NOW()),
  (9002, '이담', 'AUTHOR', NOW()),
  (2001, '독자1', 'READER', NOW()),
  (2002, '독자2', 'READER', NOW()),
  (2003, '독자3', 'READER', NOW()),
  (2004, '독자4', 'READER', NOW()),
  (2005, '독자5', 'READER', NOW());

INSERT IGNORE INTO webtoons (id, author_id, title, description, weekday,
                             thumbnail_url, thumbnail_width, thumbnail_height, created_at) VALUES
  (101, 9001, '달빛 아래 검객', '몰락한 검문의 마지막 제자 이야기', 'MON',
   'https://img.example.com/t/101/thumb_a1f3.jpg', 434, 330, NOW()),
  (102, 9002, '푸른 정원', '정원사와 고양이의 하루', 'TUE',
   'https://img.example.com/t/102/thumb_b2c4.jpg', 434, 330, NOW());

-- 작품 101: 1~3화 무료, 4화 유료(6일 뒤 무료 전환), 5화 미공개(내일 공개)
INSERT IGNORE INTO episodes (id, webtoon_id, episode_no, title,
                             thumbnail_url, thumbnail_width, thumbnail_height,
                             open_at, free_at, price, notified_at, created_at, updated_at) VALUES
  (1001, 101, 1, '1화 검을 든 이유', 'https://img.example.com/e/101/1/thumb_0001.jpg', 202, 120,
   NOW() - INTERVAL 28 DAY, NOW() - INTERVAL 21 DAY, 2, NOW() - INTERVAL 28 DAY, NOW(), NOW()),
  (1002, 101, 2, '2화 무너진 문', 'https://img.example.com/e/101/2/thumb_0002.jpg', 202, 120,
   NOW() - INTERVAL 21 DAY, NOW() - INTERVAL 14 DAY, 2, NOW() - INTERVAL 21 DAY, NOW(), NOW()),
  (1003, 101, 3, '3화 검은 비', 'https://img.example.com/e/101/3/thumb_0003.jpg', 202, 120,
   NOW() - INTERVAL 14 DAY, NOW() - INTERVAL 7 DAY, 2, NOW() - INTERVAL 14 DAY, NOW(), NOW()),
  (1004, 101, 4, '4화 달이 뜨는 밤', 'https://img.example.com/e/101/4/thumb_0004.jpg', 202, 120,
   NOW() - INTERVAL 1 DAY, NOW() + INTERVAL 6 DAY, 2, NOW() - INTERVAL 1 DAY, NOW(), NOW()),
  (1005, 101, 5, '5화 칼끝의 맹세', 'https://img.example.com/e/101/5/thumb_0005.jpg', 202, 120,
   NOW() + INTERVAL 1 DAY, NOW() + INTERVAL 8 DAY, 2, NULL, NOW(), NOW()),
  (2001, 102, 1, '1화 첫 싹', 'https://img.example.com/e/102/1/thumb_0001.jpg', 202, 120,
   NOW() - INTERVAL 7 DAY, NOW() - INTERVAL 7 DAY, 0, NOW() - INTERVAL 7 DAY, NOW(), NOW());

INSERT IGNORE INTO episode_images (id, episode_id, seq, url, width, height) VALUES
  (1, 1001, 1, 'https://img.example.com/e/101/1/001_a001.jpg', 690, 1600),
  (2, 1001, 2, 'https://img.example.com/e/101/1/002_a002.jpg', 690, 1600),
  (3, 1002, 1, 'https://img.example.com/e/101/2/001_b001.jpg', 690, 1600),
  (4, 1002, 2, 'https://img.example.com/e/101/2/002_b002.jpg', 690, 1600),
  (5, 1003, 1, 'https://img.example.com/e/101/3/001_c001.jpg', 690, 1600),
  (6, 1003, 2, 'https://img.example.com/e/101/3/002_c002.jpg', 690, 1600),
  (7, 1004, 1, 'https://img.example.com/e/101/4/001_d001.jpg', 690, 1600),
  (8, 1004, 2, 'https://img.example.com/e/101/4/002_d002.jpg', 690, 1600),
  (9, 1005, 1, 'https://img.example.com/e/101/5/001_e001.jpg', 690, 1600),
  (10, 2001, 1, 'https://img.example.com/e/102/1/001_f001.jpg', 690, 1600);

-- 독자 2001이 작품 101을 관심 등록
INSERT IGNORE INTO subscriptions (id, user_id, webtoon_id, created_at) VALUES
  (1, 2001, 101, NOW() - INTERVAL 30 DAY);

-- 독자 2001의 쿠키 10개 (지갑 잔액 = 내역 합계)
-- 지갑은 사용자마다 하나씩 (1:1)
INSERT IGNORE INTO cookie_wallets (user_id, balance, updated_at) VALUES
  (2001, 10, NOW()),
  (2002, 0, NOW()),
  (9001, 0, NOW()),
  (9002, 0, NOW()),
  (2003, 0, NOW()),
  (2004, 0, NOW()),
  (2005, 0, NOW());
INSERT IGNORE INTO cookie_histories (id, user_id, type, amount, episode_id, idempotency_key, created_at) VALUES
  (1, 2001, 'CHARGE', 10, NULL, '00000000-0000-0000-0000-000000000001', NOW());

-- 작품의 관심 등록자 수를 실제 관심 행 수에 맞춘다
UPDATE webtoons w
SET w.subscriber_count = (SELECT COUNT(*) FROM subscriptions s WHERE s.webtoon_id = w.id);
