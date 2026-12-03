package com.kwiyoon.nwebtoon.common.repository;

import com.kwiyoon.nwebtoon.common.domain.User;
import com.kwiyoon.nwebtoon.common.dto.UserName;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, Long> {

  @Query(
      "select new com.kwiyoon.nwebtoon.common.dto.UserName(u.id, u.name)"
          + " from User u where u.id in :ids")
  List<UserName> findNames(Collection<Long> ids);
}
