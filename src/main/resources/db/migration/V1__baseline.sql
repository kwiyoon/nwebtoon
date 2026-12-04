-- 기준 스키마. 이 시점의 엔티티가 만든 스키마와 같다 (부하 테스트 DB는 이 버전으로 기준 표시 후 이어서 적용)
-- 테이블을 이름순으로 만들므로, 만드는 동안만 외래 키 검사를 끈다
SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE `cookie_histories` (
  `amount` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `episode_id` bigint DEFAULT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `type` varchar(10) NOT NULL,
  `idempotency_key` varchar(36) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cookie_histories_user_idempotency_key` (`user_id`,`idempotency_key`),
  CONSTRAINT `cookie_histories_chk_1` CHECK ((`type` in (_utf8mb4'CHARGE',_utf8mb4'USE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `cookie_wallets` (
  `balance` int NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `episode_images` (
  `height` int NOT NULL,
  `seq` int NOT NULL,
  `width` int NOT NULL,
  `episode_id` bigint NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `url` varchar(500) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_episode_images_episode_seq` (`episode_id`,`seq`),
  CONSTRAINT `FKnbdecm8r43d4fqt66p1epuq6c` FOREIGN KEY (`episode_id`) REFERENCES `episodes` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `episode_passes` (
  `episode_id` bigint NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `purchased_at` datetime(6) NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_episode_passes_user_episode` (`user_id`,`episode_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `episodes` (
  `episode_no` int NOT NULL,
  `price` int NOT NULL,
  `thumbnail_height` int NOT NULL,
  `thumbnail_width` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `free_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `notified_at` datetime(6) DEFAULT NULL,
  `open_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `webtoon_id` bigint NOT NULL,
  `title` varchar(100) NOT NULL,
  `thumbnail_url` varchar(500) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_episodes_webtoon_episode_no` (`webtoon_id`,`episode_no`),
  CONSTRAINT `FKt7825d4xlud8fq2j1bmcn73bg` FOREIGN KEY (`webtoon_id`) REFERENCES `webtoons` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `notifications` (
  `created_at` datetime(6) NOT NULL,
  `episode_id` bigint NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `type` varchar(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notifications_user_episode` (`user_id`,`episode_id`),
  CONSTRAINT `notifications_chk_1` CHECK ((`type` = _utf8mb4'NEW_EPISODE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `subscriptions` (
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `webtoon_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_subscriptions_user_webtoon` (`user_id`,`webtoon_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `users` (
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `role` varchar(20) NOT NULL,
  `name` varchar(50) NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `users_chk_1` CHECK ((`role` in (_utf8mb4'AUTHOR',_utf8mb4'READER')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `webtoons` (
  `thumbnail_height` int NOT NULL,
  `thumbnail_width` int NOT NULL,
  `weekday` varchar(3) NOT NULL,
  `author_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(100) NOT NULL,
  `thumbnail_url` varchar(500) NOT NULL,
  `description` varchar(1000) DEFAULT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `webtoons_chk_1` CHECK ((`weekday` in (_utf8mb4'MON',_utf8mb4'TUE',_utf8mb4'WED',_utf8mb4'THU',_utf8mb4'FRI',_utf8mb4'SAT',_utf8mb4'SUN')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET FOREIGN_KEY_CHECKS = 1;
