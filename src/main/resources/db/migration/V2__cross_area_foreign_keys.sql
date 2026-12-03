-- 영역 간 외래 키. 코드(JPA)는 번호로만 참조하고, 단일 DB인 동안 무결성은 DB가 보장한다.
-- 영역의 테이블을 다른 DB로 나눌 때 그 경계를 넘는 제약을 걷어낸다.

ALTER TABLE webtoons
  ADD CONSTRAINT fk_webtoons_author FOREIGN KEY (author_id) REFERENCES users (id);

ALTER TABLE subscriptions
  ADD CONSTRAINT fk_subscriptions_user FOREIGN KEY (user_id) REFERENCES users (id),
  ADD CONSTRAINT fk_subscriptions_webtoon FOREIGN KEY (webtoon_id) REFERENCES webtoons (id);

ALTER TABLE episode_passes
  ADD CONSTRAINT fk_episode_passes_user FOREIGN KEY (user_id) REFERENCES users (id),
  ADD CONSTRAINT fk_episode_passes_episode FOREIGN KEY (episode_id) REFERENCES episodes (id);

ALTER TABLE notifications
  ADD CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id),
  ADD CONSTRAINT fk_notifications_episode FOREIGN KEY (episode_id) REFERENCES episodes (id);

ALTER TABLE cookie_wallets
  ADD CONSTRAINT fk_cookie_wallets_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE cookie_histories
  ADD CONSTRAINT fk_cookie_histories_user FOREIGN KEY (user_id) REFERENCES users (id),
  ADD CONSTRAINT fk_cookie_histories_episode FOREIGN KEY (episode_id) REFERENCES episodes (id);
