package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.Webtoon;
import com.kwiyoon.nwebtoon.content.domain.Weekday;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface WebtoonRepository extends JpaRepository<Webtoon, Long> {

  List<Webtoon> findByWeekday(Weekday weekday);

  @Query("select w.id from Webtoon w order by w.id")
  List<Long> findAllIds();

  /** 관심 등록자 수만 기본 키로 읽는다. 작품이 없으면 null. */
  @Query("select w.subscriberCount from Webtoon w where w.id = :id")
  Long findSubscriberCount(Long id);

  /**
   * 관심 등록·취소용. 작품 행에 쓰기 락을 걸어 같은 작품의 등록·취소를 차례로 처리한다. 관심 행을 넣을 때 FK 검사가 작품 행에 공유 락을 걸기 때문에, 쓰기 락을
   * 나중에 잡으면 두 요청이 서로의 공유 락을 기다리는 데드락이 난다. 그래서 트랜잭션의 첫 쿼리로 잡는다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select w from Webtoon w where w.id = :id")
  Optional<Webtoon> findForUpdate(Long id);
}
