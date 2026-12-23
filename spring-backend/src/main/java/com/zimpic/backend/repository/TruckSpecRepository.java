package com.zimpic.backend.repository;

import com.zimpic.backend.entity.TruckSpec;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TruckSpecRepository extends JpaRepository<TruckSpec, Long> {
  List<TruckSpec> findByActiveTrue();
}
