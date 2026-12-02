package com.kwiyoon.nwebtoon;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class NwebtoonApplication {

  public static void main(String[] args) {
    // Pin JVM default time zone regardless of host settings
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    SpringApplication.run(NwebtoonApplication.class, args);
  }
}
