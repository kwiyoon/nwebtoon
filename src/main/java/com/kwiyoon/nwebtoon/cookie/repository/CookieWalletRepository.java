package com.kwiyoon.nwebtoon.cookie.repository;

import com.kwiyoon.nwebtoon.cookie.domain.CookieWallet;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CookieWalletRepository extends JpaRepository<CookieWallet, Long> {

  /** 지갑에 쓰기 잠금. 같은 독자의 충전·구매를 차례로 처리한다. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select w from CookieWallet w where w.userId = :userId")
  Optional<CookieWallet> findForUpdate(Long userId);
}
