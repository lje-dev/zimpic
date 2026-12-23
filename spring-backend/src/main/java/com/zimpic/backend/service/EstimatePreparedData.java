package com.zimpic.backend.service;

import com.zimpic.backend.entity.BoxRule;
import com.zimpic.backend.entity.Furniture;
import com.zimpic.backend.entity.TruckSpec;
import com.zimpic.backend.entity.VisionImage;
import lombok.Getter;

import java.util.List;
import java.util.Map;


/**
 * 박스 정보, 트럭 제원, 이미지(방) 추론 결과, 가구 데이터를 계산 전에 담아두는 임시 객체
**/

@Getter
public class EstimatePreparedData {

  private final Map<Long, VisionImage> visionImagesById;
  private final Map<Long, Furniture> furnitureById;
  private final BoxRule boxRule;
  private final List<TruckSpec> truckSpecs;

  public EstimatePreparedData(
      Map<Long, VisionImage> visionImagesById,
      Map<Long, Furniture> furnitureById,
      BoxRule boxRule,
      List<TruckSpec> truckSpecs) {
    this.visionImagesById = visionImagesById;
    this.furnitureById = furnitureById;
    this.boxRule = boxRule;
    this.truckSpecs = truckSpecs;
  }
}
