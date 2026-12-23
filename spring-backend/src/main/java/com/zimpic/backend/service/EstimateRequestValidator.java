package com.zimpic.backend.service;

import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.zimpic.backend.dto.request.EstimateCreateRequest;
import com.zimpic.backend.dto.request.EstimateRoomRequest;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

/**
 * 견적 생성 요청의 필드 간 관계와 방 목록을 검증하는 클래스.
 * 도착지 정보의 조합, 이미지와 방 순서의 중복, 방별 가구 목록을 확인함
 */
@Component
public class EstimateRequestValidator {
  public void validate(EstimateCreateRequest request) {
    if (request == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST, "견적 요청이 비어 있습니다.");
    }

    if (request.getDestAddress() == null) {
      if (request.getDestFloor() != null || request.getDestHasElevator() != null || request.getDestUseLadder() != null) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "도착지가 미정이라면 도착지 정보를 비워 주세요.");
      }
    } else if (request.getDestAddress().isBlank() || request.getDestFloor() == null || request.getDestFloor() < 0 || request.getDestHasElevator() == null || request.getDestUseLadder() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST, "도착지 주소, 층, 엘리베이터와 사다리차 여부를 입력해 주세요.");
    }

    if (request.getRooms() == null || request.getRooms().isEmpty()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST, "견적에 포함할 방을 선택해 주세요.");
    }

    Set<Long> imageIds = new HashSet<>();
    Set<Integer> orders = new HashSet<>();
    for (EstimateRoomRequest room : request.getRooms()) {
      if (room == null || room.getVisionImageId() == null || room.getSortOrder() == null) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "방의 이미지와 순서를 확인해 주세요.");
      }
      if (!imageIds.add(room.getVisionImageId())) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "같은 이미지를 두 방에 사용할 수 없습니다.");
      }
      if (!orders.add(room.getSortOrder())) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "방 순서가 중복되었습니다.");
      }
      if (room.getItems() == null || room.getItems().isEmpty()) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "각 방에서 견적에 포함할 가구를 선택해 주세요.");
      }
    }
    for (int order = 1; order <= request.getRooms().size(); order++) {
      if (!orders.contains(order)) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "방 순서는 1부터 빈 번호 없이 입력해 주세요.");
      }
    }
  }

}
