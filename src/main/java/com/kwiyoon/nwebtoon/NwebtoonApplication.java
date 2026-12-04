package com.kwiyoon.nwebtoon;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class NwebtoonApplication {

  public static void main(String[] args) {
    // 호스트 설정과 관계없이 JVM 기본 시간대를 서울로 고정
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    SpringApplication.run(NwebtoonApplication.class, args);
  }
}
