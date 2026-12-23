package com.zimpic.backend.service;

import com.zimpic.backend.dto.request.EstimateCreateRequest;
import com.zimpic.backend.entity.Estimate;
import com.zimpic.backend.repository.EstimateRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * 견적 기본 정보와 방/가구/요금 결과를 DB에 저장하는 서비스.
 * 관련 저장 작업을 한 트랜잭션으로 묶어 중간에 실패하면 함께 롤백한다.
 *
 * 참고) EstimateService와의 차이점:
 * EstimateService는 견적 요청의 전체 계산 순서를 조정한다.
 */

@Service
public class EstimatePersistenceService {

  private final EstimateRepository estimateRepository;
  private final Duration retention;

  public EstimatePersistenceService(
      EstimateRepository estimateRepository,
      @Value("${estimate.retention}") Duration retention
  ) {
    this.estimateRepository = estimateRepository;
    this.retention = retention;
  }

  @Transactional
  public Estimate persist(EstimateCreateRequest request) {
    Instant createdAt = Instant.now();
    Instant expiredAt = createdAt.plus(retention);

    return estimateRepository.save(new Estimate(
        request.getMoveType(),
        request.getArea(),
        request.getOriginAddress(),
        request.getOriginFloor(),
        request.getOriginHasElevator(),
        request.getOriginUseLadder(),
        request.getDestAddress(),
        request.getDestFloor(),
        request.getDestHasElevator(),
        request.getDestUseLadder(),
        createdAt,
        expiredAt
    ));
  }
}
