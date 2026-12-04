package com.kwiyoon.nwebtoon;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

  @Bean
  @ServiceConnection
  MySQLContainer mysqlContainer() {
    // docker-compose와 같은 서울 시간대로 띄워 data.sql의 NOW()가 앱 시각과 맞게 한다
    return new MySQLContainer(DockerImageName.parse("mysql:8.4"))
        .withEnv("TZ", "Asia/Seoul")
        .withCommand("--default-time-zone=+09:00");
  }
}
