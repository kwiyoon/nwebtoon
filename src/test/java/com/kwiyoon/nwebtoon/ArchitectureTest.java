package com.kwiyoon.nwebtoon;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;

/** 패키지 간 의존 규칙과 패키지 안 계층 규칙. */
@AnalyzeClasses(
    packages = "com.kwiyoon.nwebtoon",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  private static final String ROOT = "com.kwiyoon.nwebtoon";

  @ArchTest
  static final ArchRule noCyclesBetweenPackages =
      slices()
          .matching(ROOT + ".(*)..")
          .should()
          .beFreeOfCycles()
          .because("[#3-AC7] 기능 패키지 사이에 순환 의존이 없어야 한다");

  @ArchTest
  static final ArchRule contentDoesNotDependOnOthers =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".content..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".cookie..", ROOT + ".notification..")
          .because("[#3-AC7] content는 cookie·notification을 참조하지 않는다");

  @ArchTest
  static final ArchRule statDoesNotDependOnOthers =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".stat..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".content..", ROOT + ".cookie..", ROOT + ".notification..")
          .because("[#14-AC8] stat은 작품 번호로만 조회수를 다루고, 작품 정보는 content가 붙인다");

  @ArchTest
  static final ArchRule requestAndServiceDoNotKnowMessaging =
      noClasses()
          .that()
          .resideInAnyPackage("..controller..", "..service..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".content.messaging..",
              ROOT + ".stat.messaging..",
              "org.springframework.data.redis.connection.stream..")
          .because("[#21-AC8] 회차 보기와 조회수 집계는 포트만 알고 메시징 기술(Redis Streams)은 어댑터만 안다");

  @ArchTest
  static final ArchRule entitiesResideInDomain =
      classes()
          .that()
          .areAnnotatedWith(Entity.class)
          .or()
          .areAnnotatedWith(Embeddable.class)
          .should()
          .resideInAPackage(ROOT + ".*.domain..")
          .because("[#3-AC7] 엔티티는 각 패키지의 domain에만 두어야 다른 패키지의 엔티티 참조 금지 규칙이 빠짐없이 적용된다");

  @ArchTest static final ArchRule contentDoesNotUseOtherEntities = noOtherDomain("content");

  @ArchTest static final ArchRule cookieDoesNotUseOtherEntities = noOtherDomain("cookie");

  @ArchTest
  static final ArchRule notificationDoesNotUseOtherEntities = noOtherDomain("notification");

  @ArchTest static final ArchRule commonDoesNotUseOtherEntities = noOtherDomain("common");

  @ArchTest
  static final ArchRule layersFlowOneWay =
      layeredArchitecture()
          .consideringOnlyDependenciesInLayers()
          .layer("Controller")
          .definedBy("..controller..")
          .layer("Service")
          .definedBy("..service..")
          .layer("Repository")
          .definedBy("..repository..")
          .whereLayer("Controller")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("Service")
          .mayOnlyBeAccessedByLayers("Controller", "Service")
          .whereLayer("Repository")
          .mayOnlyBeAccessedByLayers("Service")
          .because("controller → service → repository 한 방향이어야 나중에 헥사고날로 옮기기 쉽다");

  @ArchTest
  static final ArchRule controllersDoNotUseEntities =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .areAnnotatedWith(Entity.class)
          .because("엔티티는 컨트롤러 밖(응답)으로 내보내지 않고 record로 바꿔 응답한다");

  @ArchTest static final ArchRule contentDoesNotUseOtherRepositories = noOtherRepository("content");

  @ArchTest static final ArchRule cookieDoesNotUseOtherRepositories = noOtherRepository("cookie");

  @ArchTest
  static final ArchRule notificationDoesNotUseOtherRepositories = noOtherRepository("notification");

  @ArchTest static final ArchRule statDoesNotUseOtherRepositories = noOtherRepository("stat");

  @ArchTest static final ArchRule statDoesNotUseOtherEntities = noOtherDomain("stat");

  // 다른 패키지의 데이터는 그 패키지의 서비스를 통해서만 얻는다
  private static ArchRule noOtherRepository(String area) {
    return noClasses()
        .that()
        .resideInAPackage(ROOT + "." + area + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            java.util.stream.Stream.of("common", "content", "cookie", "notification", "stat")
                .filter(other -> !other.equals(area))
                .map(other -> ROOT + "." + other + ".repository..")
                .toArray(String[]::new))
        .because("다른 패키지의 데이터는 그 패키지의 서비스를 통해서만 얻는다")
        .allowEmptyShould(true);
  }

  private static ArchRule noOtherDomain(String area) {
    return noClasses()
        .that()
        .resideInAPackage(ROOT + "." + area + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            java.util.stream.Stream.of("common", "content", "cookie", "notification", "stat")
                .filter(other -> !other.equals(area))
                .map(other -> ROOT + "." + other + ".domain..")
                .toArray(String[]::new))
        .because("[#3-AC7] 다른 패키지의 엔티티는 직접 참조하지 않고 번호로만 참조한다")
        .allowEmptyShould(true);
  }
}
