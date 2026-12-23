package com.zimpic.backend.service;

import com.zimpic.backend.dto.request.EstimateCreateRequest;
import com.zimpic.backend.dto.request.EstimateItemRequest;
import com.zimpic.backend.dto.request.EstimateRoomRequest;
import com.zimpic.backend.entity.BoxRule;
import com.zimpic.backend.entity.Furniture;
import com.zimpic.backend.entity.TruckSpec;
import com.zimpic.backend.entity.VisionImage;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import com.zimpic.backend.repository.BoxRuleRepository;
import com.zimpic.backend.repository.FurnitureRepository;
import com.zimpic.backend.repository.TruckSpecRepository;
import com.zimpic.backend.repository.VisionImageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;


/**
 * 견적 계산 전 요청의 이미지, 가구, 박스 정책, 이용 차량 등을 확인하는 서비스
**/

@Service
public class EstimatePreparedService {

  private final VisionImageRepository visionImageRepository;
  private final FurnitureRepository furnitureRepository;
  private final BoxRuleRepository boxRuleRepository;
  private final TruckSpecRepository truckSpecRepository;

  public EstimatePreparedService(
      VisionImageRepository visionImageRepository,
      FurnitureRepository furnitureRepository,
      BoxRuleRepository boxRuleRepository,
      TruckSpecRepository truckSpecRepository
  ) {
    this.visionImageRepository = visionImageRepository;
    this.furnitureRepository = furnitureRepository;
    this.boxRuleRepository = boxRuleRepository;
    this.truckSpecRepository = truckSpecRepository;
  }

  @Transactional(readOnly = true)
  public EstimatePreparedData load(EstimateCreateRequest request) {
    Instant now = Instant.now();

    // 요청에 있는 이미지(rooms.vision_image_id)를 한번만 조회해 가져오기 위한 ID 수집
    // 견적 요청에는 vision_image_id만 있고 실제 image에 대한 정보는 없음. 이 아이디로 실제 이미지 데이터를 조회하기 위해 모아둠.
    Set<Long> visionImageIds = request.getRooms().stream()
        .map(EstimateRoomRequest::getVisionImageId)
        .collect(Collectors.toSet());

    // 요청에 있는 방들의 가구(rooms.items.furniture_id)를 한번만 조회해서 정책 정보를 가져오기 위한 ID 수집
    Set<Long> furnitureIds = request.getRooms().stream()
        .flatMap(room->room.getItems().stream())
        .map(EstimateItemRequest::getFurnitureId)
        .collect(Collectors.toSet());


    // 1. 요청 이미지가 실제로 유효한지 확인
    Map<Long, VisionImage> imageIdsByRequest = new HashMap<>();

    // 1-1. vision_image 테이블에서 요청에 있는 이미지 아이디로 visionImage 데이터를 가져와 Map에 담기
    Iterable<VisionImage> foundImages = visionImageRepository.findAllById(visionImageIds);
    for (VisionImage image : foundImages) {
      imageIdsByRequest.put(image.getId(), image);
    }

    // 1-2. 요청 아이디를 순회하며 Map에 담은 이미지 꺼내 확인
    // DB에 해당 이미지 데이터 행이 실제로 있는지, 만료됐는지 검증
    for (Long id : visionImageIds) {
      VisionImage image = imageIdsByRequest.get(id);
      if (image == null){
        throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "견적에 사용할 이미지를 찾을 수 없습니다.");
      }
      if (image.getExpiresAt() == null || !image.getExpiresAt().isAfter(now)) {
        throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "만료된 이미지입니다. 이미지를 다시 분석해 주세요.");
      }
      if (image.getImage() == null || image.getImage().isBlank()) {
        throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "이미지 저장 정보를 확인할 수 없습니다.");
      }
    }


    // 2. 요청의 가구 id가 모두 정책 가구 데이터에 있는지 확인
    Map<Long, Furniture> furnitureIdsByRequest = new HashMap<>();

    // 2-1. furniture 테이블에서 요청에 있는 가구 id로 데이터를 찾아 Map에 담기
    Iterable<Furniture> foundFurniture = furnitureRepository.findAllById(furnitureIds);
    for (Furniture furniture : foundFurniture) {
      furnitureIdsByRequest.put(furniture.getId(), furniture);
    }

    // 2-2. 요청 아이디를 순회하며 Map에 담아둔 가구데이터가 있는지 확인
    for (Long id : furnitureIds) {
      if (!furnitureIdsByRequest.containsKey(id)) {
        throw new BusinessException(ErrorCode.FURNITURE_NOT_FOUND, "해당 가구 정보를 찾을 수 없습니다.");
      }
    }


    // 3. 요청 평수 범위에 해당하는 박스 정책이 있는지 확인
    BoxRule boxRule = boxRuleRepository.findActiveTrueByArea(request.getArea()).orElseThrow(() ->
        new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "평수에 맞는 박스 개수 정책을 확인할 수 없습니다.")  );


    // 4. 사용 가능한 (활성화된) 트럭 리스트를 모아 담아두기
    List<TruckSpec> truckSpec = truckSpecRepository.findByActiveTrue();
    if (truckSpec.isEmpty()) {
      throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "사용 가능한 이사 차량 규격이 없습니다.");
    }


    return new EstimatePreparedData(
        imageIdsByRequest,
        furnitureIdsByRequest,
        boxRule,
        truckSpec
    );

  }
}
