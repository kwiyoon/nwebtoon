package com.kwiyoon.nwebtoon;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class NwebtoonApplicationTests {

  @Autowired JdbcTemplate jdbc;

  @Test
  void contextLoads() {}

  @Test
  @DisplayName("[#3-AC8] local·test 프로필이 아니면 샘플 데이터를 넣지 않는다")
  void sampleDataIsNotLoadedWithoutProfile() {
    Integer users = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
    assertThat(users).isZero();
  }
}
