package com.kwiyoon.nwebtoon.content;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품·회차 조회 API. 샘플 데이터 기준: 작품 101(월) 1~3화 무료 전환 후, 4화 유료 구간, 5화 내일 공개 / 작품 102(화) 1화 가격 0. 독자 2001은
 * 작품 101 관심 등록. 테스트에서 넣은 데이터는 트랜잭션으로 되돌린다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class WebtoonQueryApiTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  private static MockHttpServletRequestBuilder as(long userId, String url) {
    return get(url).header("X-User-Id", userId);
  }

  @Nested
  class 공통 {

    @Test
    @DisplayName("[#4-AC1] X-User-Id가 없거나 숫자가 아니면 400")
    void userIdRequired() throws Exception {
      mvc.perform(get("/api/v1/webtoons/101"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
      mvc.perform(get("/api/v1/webtoons/101").header("X-User-Id", "abc"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
    }

    @Test
    @DisplayName("[#4-AC1] 사용자 번호를 쓰지 않는 API도 헤더가 없으면 400, /api 밖은 검사하지 않는다")
    void headerCheckedForAllApis() throws Exception {
      mvc.perform(get("/api/v1/webtoons?weekday=MON"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
      mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("[#4-AC4] 지원하지 않는 메서드도 공통 오류 형식(405)으로 응답하고 허용 메서드를 알려 준다")
    void methodNotAllowedUsesCommonFormat() throws Exception {
      mvc.perform(post("/api/v1/webtoons/101").header("X-User-Id", 2001))
          .andExpect(status().isMethodNotAllowed())
          .andExpect(header().string("Allow", org.hamcrest.Matchers.containsString("GET")))
          .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("[#4-AC2] 시각은 +09:00으로 응답한다")
    void timesAreKst() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.items[0].openAt").value(endsWith("+09:00")))
          .andExpect(jsonPath("$.episodes.items[0].freeAt").value(endsWith("+09:00")));
    }

    @Test
    @DisplayName("[#4-AC3] 목록 크기는 기본 20, 50을 넘으면 50")
    void sizeIsClamped() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.size").value(20));
      mvc.perform(as(2001, "/api/v1/webtoons/101?size=100"))
          .andExpect(jsonPath("$.episodes.size").value(50));
      // 정수 범위를 넘는 큰 크기도 거부하지 않고 50으로 줄인다
      mvc.perform(as(2001, "/api/v1/webtoons/101?size=2147483648"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.episodes.size").value(50));
    }

    @Test
    @DisplayName("[#4-AC4] 없는 작품·회차는 404")
    void notFound() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/999"))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("WEBTOON_NOT_FOUND"));
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/99"))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("EPISODE_NOT_FOUND"));
    }

    @Test
    @DisplayName("[#4-AC5] 공개 전 회차는 목록·개수·다음 회차에 없고 회차 보기는 404")
    void unopenedEpisodeIsHidden() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.totalCount").value(4))
          .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(not(contains(5))));
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/5"))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("EPISODE_NOT_FOUND"));
      // 4화(유료 구간)는 열람권이 있는 독자로 본다. 다음 회차(5화)는 공개 전이라 없다
      jdbc.update(
          "INSERT INTO episode_passes (user_id, episode_id, purchased_at) VALUES (2002, 1004, NOW())");
      mvc.perform(as(2002, "/api/v1/webtoons/101/episodes/4"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.nextEpisodeNo").value(nullValue()));
    }
  }

  @Nested
  class 요일별_작품_목록 {

    @Test
    @DisplayName("[#4-AC6] 요일은 필수이고 그 요일 작품만 응답한다")
    void weekdayFilter() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons")).andExpect(status().isBadRequest());
      mvc.perform(as(2001, "/api/v1/webtoons?weekday=TUE"))
          .andExpect(jsonPath("$.weekday").value("TUE"))
          .andExpect(jsonPath("$.items[*].webtoonId").value(contains(102)));
    }

    @Test
    @DisplayName("[#4-AC7] 인기순은 관심 등록자 수, 업데이트순은 최근 공개 시각 순이다")
    void sortOrders() throws Exception {
      // 월요일 작품 103: 관심 0명, 회차는 방금 공개
      insertWebtoon(103);
      jdbc.update(
          "INSERT INTO episodes (webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
              + " thumbnail_height, open_at, free_at, price, created_at, updated_at)"
              + " VALUES (103, 1, '1화', 'u', 1, 1, NOW(), NOW(), 0, NOW(), NOW())");

      mvc.perform(as(2001, "/api/v1/webtoons?weekday=MON&sort=POPULAR"))
          .andExpect(jsonPath("$.items[*].webtoonId").value(contains(101, 103)));
      mvc.perform(as(2001, "/api/v1/webtoons?weekday=MON&sort=UPDATE"))
          .andExpect(jsonPath("$.items[*].webtoonId").value(contains(103, 101)));
    }

    @Test
    @DisplayName("[#4-AC8] 각 작품에 번호·제목·작가 이름·썸네일·관심 수·오늘 업데이트 여부를 담는다")
    void itemFields() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons?weekday=MON"))
          .andExpect(jsonPath("$.items[0].webtoonId").value(101))
          .andExpect(jsonPath("$.items[0].title").value("달빛 아래 검객"))
          .andExpect(jsonPath("$.items[0].author").value("한서"))
          .andExpect(jsonPath("$.items[0].thumbnail.url").exists())
          .andExpect(jsonPath("$.items[0].thumbnail.width").value(434))
          .andExpect(jsonPath("$.items[0].subscriberCount").value(1))
          .andExpect(jsonPath("$.items[0].updatedToday").isBoolean());
    }

    @Test
    @DisplayName("[#4-AC9] 오늘 공개 시각이 지난 회차가 있을 때만 오늘 업데이트")
    void updatedToday() throws Exception {
      // 샘플의 최근 공개는 어제(4화)
      mvc.perform(as(2001, "/api/v1/webtoons?weekday=MON"))
          .andExpect(jsonPath("$.items[0].updatedToday").value(false));

      jdbc.update(
          "INSERT INTO episodes (webtoon_id, episode_no, title, thumbnail_url, thumbnail_width,"
              + " thumbnail_height, open_at, free_at, price, created_at, updated_at)"
              + " VALUES (101, 6, '6화', 'u', 1, 1, NOW(), NOW() + INTERVAL 7 DAY, 2, NOW(), NOW())");
      mvc.perform(as(2001, "/api/v1/webtoons?weekday=MON"))
          .andExpect(jsonPath("$.items[0].updatedToday").value(true));
    }
  }

  @Nested
  class 작품_상세와_회차_목록 {

    @Test
    @DisplayName("[#4-AC10] 페이지 번호로 특정 페이지에 바로 간다")
    void pageNumber() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101?page=2&size=2"))
          .andExpect(jsonPath("$.episodes.page").value(2))
          .andExpect(jsonPath("$.episodes.totalPages").value(2))
          .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(contains(2, 1)));
    }

    @Test
    @DisplayName("[#4-AC10] 페이지 번호가 너무 커 건너뛸 개수가 정수 범위를 넘으면 500이 아니라 400")
    void hugePageIsRejected() throws Exception {
      // 크기 20 기준 건너뛸 개수 상한: (107374183 - 1) * 20 = 2147483640 ≤ Integer.MAX_VALUE
      mvc.perform(as(2001, "/api/v1/webtoons/101?page=107374183"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.episodes.items", hasSize(0)));
      mvc.perform(as(2001, "/api/v1/webtoons/101?page=107374184"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    @DisplayName("[#4-AC11] 최신순이 기본이고 1화부터도 된다")
    void order() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(contains(4, 3, 2, 1)));
      mvc.perform(as(2001, "/api/v1/webtoons/101?order=ASC"))
          .andExpect(jsonPath("$.episodes.items[*].episodeNo").value(contains(1, 2, 3, 4)));
    }

    @Test
    @DisplayName("[#4-AC12] 전체 회차 수는 공개된 회차만 센다")
    void totalCountOnlyOpened() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.totalCount").value(4))
          .andExpect(jsonPath("$.episodes.totalPages").value(1));
    }

    @Test
    @DisplayName("[#4-AC13] 열람 상태는 요청 시각 기준 (가격 0 또는 무료 전환 후면 FREE)")
    void access() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101?order=ASC"))
          .andExpect(
              jsonPath("$.episodes.items[*].access")
                  .value(contains("FREE", "FREE", "FREE", "PAID")));
      mvc.perform(as(2001, "/api/v1/webtoons/102"))
          .andExpect(jsonPath("$.episodes.items[0].access").value("FREE"));
    }

    @Test
    @DisplayName("[#4-AC14] 내 관심 여부와 내 구매 여부는 요청한 사용자 기준")
    void perUserFlags() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.webtoon.subscribedByMe").value(true))
          .andExpect(jsonPath("$.webtoon.author").value("한서"))
          .andExpect(jsonPath("$.webtoon.subscriberCount").value(1));
      mvc.perform(as(2002, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.webtoon.subscribedByMe").value(false))
          .andExpect(jsonPath("$.episodes.items[0].purchasedByMe").value(false));

      jdbc.update(
          "INSERT INTO episode_passes (user_id, episode_id, purchased_at) VALUES (2002, 1004, NOW())");
      mvc.perform(as(2002, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.items[0].episodeNo").value(4))
          .andExpect(jsonPath("$.episodes.items[0].purchasedByMe").value(true));
      mvc.perform(as(2001, "/api/v1/webtoons/101"))
          .andExpect(jsonPath("$.episodes.items[0].purchasedByMe").value(false));
    }
  }

  @Nested
  class 회차_보기 {

    @Test
    @DisplayName("[#4-AC15] 이미지는 순서대로 전부 응답한다")
    void imagesInOrder() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/1"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.images", hasSize(2)))
          .andExpect(jsonPath("$.images[*].seq").value(contains(1, 2)))
          .andExpect(jsonPath("$.images[0].url").value(endsWith("001_a001.jpg")));
    }

    @Test
    @DisplayName("[#4-AC16] 유료 구간 회차를 구매하지 않으면 403과 가격·무료 전환 시각")
    void purchaseRequired() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/4"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("PURCHASE_REQUIRED"))
          .andExpect(jsonPath("$.webtoonId").value(101))
          .andExpect(jsonPath("$.episodeNo").value(4))
          .andExpect(jsonPath("$.price").value(2))
          .andExpect(jsonPath("$.freeAt").value(endsWith("+09:00")))
          .andExpect(jsonPath("$.images").doesNotExist());

      jdbc.update(
          "INSERT INTO episode_passes (user_id, episode_id, purchased_at) VALUES (2001, 1004, NOW())");
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/4"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.images", hasSize(2)));
    }

    @Test
    @DisplayName("[#4-AC17] 무료 전환 시각이 지난 회차와 가격 0 회차는 누구나 본다")
    void freeEpisodes() throws Exception {
      mvc.perform(as(2002, "/api/v1/webtoons/101/episodes/3")).andExpect(status().isOk());
      mvc.perform(as(2002, "/api/v1/webtoons/102/episodes/1")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("[#4-AC18] 이전/다음 회차 번호는 공개된 회차 기준")
    void prevNext() throws Exception {
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/3"))
          .andExpect(jsonPath("$.prevEpisodeNo").value(2))
          .andExpect(jsonPath("$.nextEpisodeNo").value(4));
      mvc.perform(as(2001, "/api/v1/webtoons/101/episodes/1"))
          .andExpect(jsonPath("$.prevEpisodeNo").value(nullValue()));
    }
  }

  private void insertWebtoon(long id) {
    jdbc.update(
        "INSERT INTO webtoons (id, author_id, title, description, weekday, thumbnail_url,"
            + " thumbnail_width, thumbnail_height, created_at)"
            + " VALUES (?, 9002, '테스트 작품', null, 'MON', 'u', 1, 1, NOW())",
        id);
  }
}
