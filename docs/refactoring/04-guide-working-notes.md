# 상세가이드 4 보완을 위한 임시 주의사항

> 임시 작업 문서. `detail/04-spring-boot.md`의 15번 이후 가이드에 아래 사항을 반영하고 확인한 뒤 이 파일을 삭제한다. 기존 소스나 Django 계산 결과를 무조건 정답으로 간주하지 않는다.

## 가이드 작성 순서와 현재 소스

- 15번 Vision 가이드는 `VisionService`를 15.4의 검증 코드와 15.9의 처리 코드로 나누어 설명한다. 최종 클래스의 의존성, 생성자, 메서드가 한 파일에서 완성되는 순서로 다시 정리한다.
- `spring-backend`의 `ImageStorageService.store()`는 현재 `null`을 반환하는 작성 중 코드다. 이 상태를 완료된 구현으로 취급하지 않는다.
- 일부 공통 응답과 `StoredImage`에 `record`가 있다. 이후 소스 작업은 사용자가 선호하는 일반 클래스와 Lombok을 우선한다. 기존 클래스도 수정 범위에 포함될 때 일관성을 확인한다.
- 작업 트리에 이미 수정 중인 문서와 Spring 소스가 있다. 후속 작업 전 변경 내용을 확인하고 기존 작업을 보존한다.

## 견적 정책과 Django 구현의 차이

- `docs/04-estimate-policy.md`는 평수 구간의 **평균 박스 수**로 차량과 금액을 계산하도록 정한다. 현재 `backend/estimates/services/truck_plan.py`는 `boxes_min`을 사용한다. Spring으로 이전할 때 정책 기준을 확인하고 대표 입력의 차량·CBM·금액을 검증한다.
- 도착지 주소가 있는데 거리 API에서 오류가 발생하면 현재 Django `estimate_create.py`는 거리를 `0.0`으로 처리한다. 정책 문서는 도착지 미정과 거리 산출 실패를 구분하고, 후자를 견적 계산 불가로 안내하도록 정한다.
- `docs/04-estimate-policy.md`는 추천 차량 산정과 3D 화면이 동일한 적재 결과를 사용하도록 정한다. 현재 Django는 차량 적재 가능 여부만 검사하고 배치 좌표를 응답하지 않으며, React `TruckLoad3D.jsx`는 자체 적재 계산을 다시 수행한다. 결과 DTO와 프론트 표시 경계를 함께 설계한다.

## React와 API 계약

- Spring 가이드는 Vision·견적 응답을 `ApiResponse.data`로 감싼다. 현재 `frontend/src/services/visionApi.js`와 `estimateApi.js`는 응답 본문을 그대로 반환한다. React 연결 단계에서 성공 응답을 일관되게 풀어야 한다.
- 실제 견적 요청은 `frontend/src/store/estimateStore.js`의 `calculateResult()`에서 만든다. `frontend/src/services/estimatePayload.js`에도 별도 payload 생성기가 있으므로 어느 경로가 사용되는지 확인하고 계약을 한곳으로 정리한다.
- 견적 요청 생성 시 `vision_image_id`가 없는 방은 제외되고, 체크한 가구가 없는 방은 `items: []`가 될 수 있다. Django serializer는 빈 `rooms`와 빈 `items`를 거부한다. 해당 화면 상태와 오류 안내를 함께 확인한다.

## 삭제 기준

15번 이후 가이드가 최종 파일 단위의 작성 순서와 검증 방법을 설명하고, 16번 견적 가이드가 위 정책 차이와 React 계약을 반영했으며, 해당 수정 사항을 검증한 다음 이 임시 문서를 삭제한다.
