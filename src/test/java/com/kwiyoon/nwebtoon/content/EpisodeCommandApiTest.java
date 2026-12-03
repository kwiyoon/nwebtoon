package com.kwiyoon.nwebtoon.content;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kwiyoon.nwebtoon.TestcontainersConfiguration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 회차 등록·수정 API. 작품 101의 작가는 9001. 5화는 내일 공개(공개 전), 1화는 공개됨. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EpisodeCommandApiTest {

  private static final ZoneOffset KST = ZoneOffset.ofHours(9);

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  private static String at(long daysFromNow) {
    return OffsetDateTime.now(KST).plusDays(daysFromNow).truncatedTo(ChronoUnit.SECONDS).toString();
  }

  private static String images(int count) {
    return IntStream.rangeClosed(1, count)
        .mapToObj(i -> "{\"url\":\"https://img/e/" + i + ".jpg\",\"width\":690,\"height\":1600}")
        .collect(Collectors.joining(",", "[", "]"));
  }

  private static String createBody(
      int episodeNo, String images, String openAt, String freeAt, int price) {
    return """
    {"episodeNo":%d,"title":"%d화","thumbnail":{"url":"https://img/t.jpg","width":202,"height":120},
     "images":%s,"openAt":"%s","freeAt":"%s","price":%d}
    """
        .formatted(episodeNo, episodeNo, images, openAt, freeAt, price);
  }

  private ResultActions register(long userId, String body) throws Exception {
    return mvc.perform(
        post("/api/v1/webtoons/101/episodes")
            .header("X-User-Id", userId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions update(long userId, int episodeNo, String body) throws Exception {
    return mvc.perform(
        patch("/api/v1/webtoons/101/episodes/" + episodeNo)
            .header("X-User-Id", userId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  @Test
  @DisplayName("[#5-AC1] 작품의 작가가 아니면 등록·수정 모두 403")
  void onlyAuthor() throws Exception {
    register(2001, createBody(6, images(2), at(1), at(8), 2))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("NOT_AUTHOR"));
    update(9002, 5, "{\"title\":\"x\"}").andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("[#5-AC2·AC11] 등록하면 201과 등록된 회차 정보를 응답한다")
  void registerReturnsCreated() throws Exception {
    register(9001, createBody(6, images(2), at(1), at(8), 2))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.webtoonId").value(101))
        .andExpect(jsonPath("$.episodeNo").value(6))
        .andExpect(jsonPath("$.title").value("6화"))
        .andExpect(jsonPath("$.price").value(2))
        .andExpect(jsonPath("$.images", hasSize(2)));
  }

  @Test
  @DisplayName("[#5-AC3] 이미지는 1~200장이고 전달 순서 그대로 보존된다")
  void imageCountAndOrder() throws Exception {
    register(9001, createBody(6, "[]", at(1), at(8), 2)).andExpect(status().isBadRequest());
    register(9001, createBody(6, images(201), at(1), at(8), 2)).andExpect(status().isBadRequest());
    register(9001, createBody(6, images(3), at(1), at(8), 2))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.images[*].seq").value(contains(1, 2, 3)))
        .andExpect(
            jsonPath("$.images[*].url")
                .value(
                    contains("https://img/e/1.jpg", "https://img/e/2.jpg", "https://img/e/3.jpg")));
  }

  @Test
  @DisplayName("[#5-AC4] 같은 작품에 같은 회차 번호를 다시 등록하면 409")
  void duplicateEpisodeNo() throws Exception {
    register(9001, createBody(1, images(1), at(1), at(8), 2))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("EPISODE_NO_DUPLICATED"));
  }

  @Test
  @DisplayName("[#5-AC5·AC12] 공개 시각이 지금 이전이거나 가격이 음수면 400")
  void scheduleAndPriceRules() throws Exception {
    register(9001, createBody(6, images(1), at(-1), at(8), 2)).andExpect(status().isBadRequest());
    register(9001, createBody(6, images(1), at(1), at(8), -1)).andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#5-AC6] 유료면 무료 전환이 공개보다 늦어야 하고, 가격 0이면 같아도 된다")
  void paidNeedsPaidWindow() throws Exception {
    String sameTime = at(1);
    register(9001, createBody(6, images(1), sameTime, sameTime, 2))
        .andExpect(status().isBadRequest());
    register(9001, createBody(6, images(1), sameTime, sameTime, 0)).andExpect(status().isCreated());
  }

  @Test
  @DisplayName("[#5-AC7·AC9] 제목·썸네일·이미지 목록을 바꾸고, 이미지 교체가 순서 고유 제약에 걸리지 않는다")
  void updateFieldsAndReplaceImages() throws Exception {
    String body =
        """
        {"title":"1화 (수정)","thumbnail":{"url":"https://img/t2.jpg","width":10,"height":10},
         "images":[{"url":"https://img/b.jpg","width":1,"height":1},{"url":"https://img/a.jpg","width":1,"height":1},{"url":"https://img/c.jpg","width":1,"height":1}]}
        """;
    update(9001, 1, body)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("1화 (수정)"))
        .andExpect(jsonPath("$.thumbnail.url").value("https://img/t2.jpg"))
        .andExpect(jsonPath("$.images[*].seq").value(contains(1, 2, 3)))
        .andExpect(
            jsonPath("$.images[*].url")
                .value(contains("https://img/b.jpg", "https://img/a.jpg", "https://img/c.jpg")));
  }

  @Test
  @DisplayName("[#5-AC9] 같은 회차에 같은 이미지 순서는 DB가 거부한다")
  void imageSeqUnique() {
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO episode_images (episode_id, seq, url, width, height)"
                    + " VALUES (1001, 1, 'dup', 1, 1)"))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("[#5-AC8] 공개 전 회차는 공개 시각을 바꿀 수 있고, 공개된 회차는 공개 시각·가격을 바꿀 수 없다")
  void rescheduleOnlyBeforeOpen() throws Exception {
    update(9001, 5, "{\"openAt\":\"%s\",\"freeAt\":\"%s\"}".formatted(at(2), at(9)))
        .andExpect(status().isOk());
    update(9001, 1, "{\"openAt\":\"%s\"}".formatted(at(2))).andExpect(status().isBadRequest());
    update(9001, 1, "{\"price\":5}").andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#5-AC12] 제목 100자·이미지 URL 500자를 넘으면 409나 500이 아니라 400")
  void lengthLimits() throws Exception {
    String longTitle = "가".repeat(101);
    register(
            9001,
            createBody(6, images(1), at(1), at(8), 2).replace("\"6화\"", "\"" + longTitle + "\""))
        .andExpect(status().isBadRequest());
    String longUrl = "https://img/" + "a".repeat(500);
    register(
            9001,
            createBody(
                6, "[{\"url\":\"" + longUrl + "\",\"width\":1,\"height\":1}]", at(1), at(8), 2))
        .andExpect(status().isBadRequest());
    update(9001, 1, "{\"title\":\"" + longTitle + "\"}").andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#5-AC6] 밀리초 아래만 다른 공개·무료 전환 시각은 같은 시각으로 보고 유료면 거부한다")
  void subMillisecondPaidWindowIsRejected() throws Exception {
    String base = OffsetDateTime.now(KST).plusDays(1).withNano(0).toString().replace("+09:00", "");
    register(
            9001, createBody(6, images(1), base + ".123456100+09:00", base + ".123456200+09:00", 2))
        .andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#5-AC8] 공개 1분 전부터는 공개 시각을 바꿀 수 없다 (수정 중 공개된 회차가 다시 숨겨지는 것 방지)")
  void rescheduleBlockedRightBeforeOpen() throws Exception {
    jdbc.update(
        "UPDATE episodes SET open_at = ?, free_at = ? WHERE id = 1005",
        java.time.LocalDateTime.now().plusSeconds(30),
        java.time.LocalDateTime.now().plusDays(7));
    update(9001, 5, "{\"openAt\":\"%s\"}".formatted(at(2))).andExpect(status().isBadRequest());
    update(9001, 5, "{\"title\":\"제목은 바꿀 수 있음\"}").andExpect(status().isOk());
  }

  @Test
  @DisplayName("[#5-AC5·AC12] 가격에 소수를 보내면 잘라서 받지 않고 400")
  void fractionalPriceRejected() throws Exception {
    register(
            9001,
            createBody(6, images(1), at(1), at(8), 0).replace("\"price\":0", "\"price\":-0.5"))
        .andExpect(status().isBadRequest());
    update(9001, 5, "{\"price\":0.9}").andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("[#5-AC10] 수정 결과는 다음 조회부터 회차 보기·작품 상세에 반영된다")
  void updateIsVisible() throws Exception {
    update(
            9001,
            1,
            "{\"title\":\"새 제목\",\"images\":[{\"url\":\"https://img/only.jpg\",\"width\":1,\"height\":1}]}")
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/webtoons/101/episodes/1").header("X-User-Id", 2002))
        .andExpect(jsonPath("$.title").value("새 제목"))
        .andExpect(jsonPath("$.images[*].url").value(contains("https://img/only.jpg")));
    mvc.perform(get("/api/v1/webtoons/101?order=ASC").header("X-User-Id", 2002))
        .andExpect(jsonPath("$.episodes.items[0].title").value("새 제목"));
  }
}
