-- 작품의 날짜별 조회수. 회차 보기가 성공할 때마다 그날 그 작품의 행을 +1 한다 (날짜·작품마다 한 행)
-- 랭킹은 날짜로 좁힌 뒤(하루 최대 작품 수만큼) 조회수로 정렬한다. 조회수 칸에 인덱스를 두면 +1마다 인덱스도 고쳐야 해 두지 않는다
CREATE TABLE daily_webtoon_views (
  view_date  DATE   NOT NULL,
  webtoon_id BIGINT NOT NULL,
  view_count BIGINT NOT NULL,
  PRIMARY KEY (view_date, webtoon_id),
  CONSTRAINT fk_daily_webtoon_views_webtoon FOREIGN KEY (webtoon_id) REFERENCES webtoons (id)
);
