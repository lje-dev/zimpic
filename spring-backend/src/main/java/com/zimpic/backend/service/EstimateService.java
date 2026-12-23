package com.zimpic.backend.service;

import com.zimpic.backend.dto.request.EstimateCreateRequest;
import com.zimpic.backend.entity.Estimate;
import org.springframework.stereotype.Service;

/**
 * 견적 요청의 전체 처리 순서를 조정하는 서비스.
 * 요청을 검증하고 계산 결과를 준비한 뒤 저장 Service에 전달한다.
 *
 * 참고) EstimatePersistenceService와의 차이점:
 * EstimatePersistenceService는 준비된 견적 결과를 한 트랜잭션으로 저장한다.
 */
@Service
public class EstimateService {

  private final EstimatePersistenceService estimatePersistenceService;
  private final EstimateRequestValidator estimateRequestValidator;

  public EstimateService(EstimatePersistenceService estimatePersistenceService,
      EstimateRequestValidator estimateRequestValidator) {
    this.estimatePersistenceService = estimatePersistenceService;
    this.estimateRequestValidator = estimateRequestValidator;
  }


  public Estimate create(EstimateCreateRequest request) {
    estimateRequestValidator.validate(request);
    return estimatePersistenceService.persist(request);
  }
}
