package com.zimpic.backend.repository;

import com.zimpic.backend.entity.BoxRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BoxRuleRepository extends JpaRepository<BoxRule, Long> {

  @Query("select b from BoxRule b where b.active = true" +
         " and b.areaMinPy <= :area and b.areaMaxPy >= :area")
  Optional<BoxRule> findActiveTrueByArea(@Param("area") Integer area);
}
