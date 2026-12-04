package com.kwiyoon.nwebtoon.content.repository;

import com.kwiyoon.nwebtoon.content.domain.EpisodePass;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EpisodePassRepository extends JpaRepository<EpisodePass, Long> {

  boolean existsByUserIdAndEpisodeId(Long userId, Long episodeId);

  Optional<EpisodePass> findByUserIdAndEpisodeId(Long userId, Long episodeId);

  /** 주어진 회차들 중 이 독자가 열람권을 가진 회차 번호(ID). */
  @Query(
      "select p.episodeId from EpisodePass p where p.userId = :userId and p.episodeId in :episodeIds")
  Set<Long> findOwnedEpisodeIds(Long userId, Collection<Long> episodeIds);
}
