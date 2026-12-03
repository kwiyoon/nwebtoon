package com.kwiyoon.nwebtoon.cookie.service;

import com.kwiyoon.nwebtoon.common.error.ApiException;
import com.kwiyoon.nwebtoon.common.time.KstTime;
import com.kwiyoon.nwebtoon.content.dto.EpisodeSummary;
import com.kwiyoon.nwebtoon.content.dto.PurchasableEpisode;
import com.kwiyoon.nwebtoon.content.service.EpisodePassService;
import com.kwiyoon.nwebtoon.content.service.NewEpisodeService;
import com.kwiyoon.nwebtoon.cookie.domain.CookieHistory;
import com.kwiyoon.nwebtoon.cookie.domain.CookieHistoryType;
import com.kwiyoon.nwebtoon.cookie.domain.CookieWallet;
import com.kwiyoon.nwebtoon.cookie.dto.ChargeResponse;
import com.kwiyoon.nwebtoon.cookie.dto.CookieBalanceResponse;
import com.kwiyoon.nwebtoon.cookie.dto.CookieHistoryItem;
import com.kwiyoon.nwebtoon.cookie.dto.PurchaseResponse;
import com.kwiyoon.nwebtoon.cookie.repository.CookieHistoryRepository;
import com.kwiyoon.nwebtoon.cookie.repository.CookieWalletRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 쿠키 충전·잔액·구매. 충전과 구매는 독자의 지갑에 쓰기 잠금을 걸고 처리해, 같은 독자의 요청이 동시에 와도 차례로 처리된다. 지갑은 사용자마다 하나씩 미리 있다. */
@Service
@RequiredArgsConstructor
public class CookieService {

  private final CookieWalletRepository walletRepository;
  private final CookieHistoryRepository historyRepository;
  private final EpisodePassService episodePassService;
  private final NewEpisodeService newEpisodeService;
  private final Clock clock;

  /** 같은 멱등 키로 다시 오면 다시 충전하지 않고 처음 응답을 돌려준다. 같은 키에 다른 수량이면 409. */
  @Transactional
  public ChargeResponse charge(Long userId, UUID idempotencyKey, int amount) {
    CookieWallet wallet = lockWallet(userId);
    // 잠금을 잡은 뒤에 확인하므로, 같은 키의 동시 요청도 두 번째는 첫 번째 내역을 본다
    Optional<CookieHistory> existing =
        historyRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey.toString());
    if (existing.isPresent()) {
      CookieHistory h = existing.get();
      if (h.getAmount() != amount) {
        throw new ApiException(
            HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "이 멱등 키는 다른 수량의 충전에 이미 쓰였습니다");
      }
      return new ChargeResponse(h.getId(), h.getAmount());
    }
    // 내역을 남기기 전에 확인해, 거부할 때 잔액과 내역이 모두 그대로 남게 한다
    if (!wallet.canCharge(amount)) {
      throw new ApiException(
          HttpStatus.CONFLICT, "COOKIE_BALANCE_LIMIT_EXCEEDED", "잔액 한도를 넘는 충전입니다");
    }
    CookieHistory history =
        historyRepository.save(CookieHistory.charge(userId, amount, idempotencyKey));
    wallet.charge(amount);
    return new ChargeResponse(history.getId(), amount);
  }

  // 잔액과 내역을 같은 시점의 데이터로 읽는다. 사이에 들어온 충전이 내역에만 보이는 일을 막는다 (MySQL 기본값과 같음을 명시)
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public CookieBalanceResponse balance(Long userId, Long cursor, int size) {
    CookieWallet wallet =
        walletRepository
            .findById(userId)
            .orElseThrow(() -> ApiException.notFound("COOKIE_WALLET_NOT_FOUND", "쿠키 지갑이 없습니다"));
    // 한 건 더 읽어 다음 페이지가 있는지 판단한다
    List<CookieHistory> rows =
        historyRepository.findPage(
            userId, cursor == null ? Long.MAX_VALUE : cursor, PageRequest.of(0, size + 1));
    boolean hasNext = rows.size() > size;
    List<CookieHistory> page = hasNext ? rows.subList(0, size) : rows;

    Map<Long, EpisodeSummary> episodes =
        newEpisodeService.findSummaries(
            page.stream().map(CookieHistory::getEpisodeId).filter(Objects::nonNull).toList());
    List<CookieHistoryItem> items =
        page.stream()
            .map(h -> {
              EpisodeSummary e = h.getEpisodeId() == null ? null : episodes.get(h.getEpisodeId());
              return new CookieHistoryItem(
                  h.getId(),
                  h.getType(),
                  h.getAmount(),
                  e == null ? null : e.webtoonId(),
                  e == null ? null : e.episodeNo(),
                  KstTime.toOffset(h.getCreatedAt()));
            })
            .toList();
    return new CookieBalanceResponse(
        wallet.getBalance(), items, hasNext ? page.getLast().getId() : null, hasNext);
  }

  /**
   * 회차 구매. 쿠키 차감, 사용 내역, 열람권 발급을 한 트랜잭션에서 처리해 함께 성공하거나 함께 실패한다. 이미 산 회차는 다시 차감하지 않고 처음 응답을 돌려준다. 지금
   * 무료인 회차는 차감·열람권 없이 성공한다.
   */
  @Transactional
  public PurchaseResponse purchase(Long userId, Long webtoonId, int episodeNo) {
    // 지갑 잠금을 이 트랜잭션의 첫 조회로 잡는다. 잠금 전에 일반 조회를 하면 MySQL이 그 시점 스냅샷을 고정해,
    // 잠금 뒤 "이미 샀나" 확인이 앞선 구매의 열람권을 못 보고 중복 발급을 시도한다
    CookieWallet wallet = lockWallet(userId);
    LocalDateTime now = LocalDateTime.now(clock);
    PurchasableEpisode episode = episodePassService.findOpened(webtoonId, episodeNo, now);

    // 잠금 뒤에 확인하므로 연속 클릭으로 겹친 요청도 두 번째는 첫 구매를 본다
    Optional<LocalDateTime> purchasedAt =
        episodePassService.findPurchasedAt(userId, episode.episodeId());
    if (purchasedAt.isPresent()) {
      int used =
          historyRepository
              .findFirstByUserIdAndEpisodeIdAndType(
                  userId, episode.episodeId(), CookieHistoryType.USE)
              .map(h -> -h.getAmount())
              .orElse(0);
      return response(episode, used, purchasedAt.get());
    }
    if (episode.free()) {
      return response(episode, 0, now);
    }
    if (!wallet.canUse(episode.price())) {
      throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_COOKIE_BALANCE", "쿠키 잔액이 부족합니다");
    }
    wallet.use(episode.price());
    historyRepository.save(CookieHistory.use(userId, episode.price(), episode.episodeId()));
    LocalDateTime issuedAt = episodePassService.issue(userId, episode.episodeId());
    return response(episode, episode.price(), issuedAt);
  }

  private CookieWallet lockWallet(Long userId) {
    return walletRepository
        .findForUpdate(userId)
        .orElseThrow(() -> ApiException.notFound("COOKIE_WALLET_NOT_FOUND", "쿠키 지갑이 없습니다"));
  }

  private static PurchaseResponse response(PurchasableEpisode e, int used, LocalDateTime at) {
    return new PurchaseResponse(e.webtoonId(), e.episodeNo(), used, KstTime.toOffset(at));
  }
}
