# 상세가이드 4-3. 견적 생성 기능 이전

이 문서는 [4번 가이드의 16번 단계](04-spring-boot.md#16-견적-기능-이전)를 파일 작성 순서로 풀어 쓴다. 구현 기준은 [견적 산출 정책](../../04-estimate-policy.md)과 화면에서 보내는 요청 계약이다. Java 예제는 일반 클래스와 Lombok을 사용한다. 아래 Java 경로의 공통 루트는 `spring-backend/src/main/java/com/zimpic/backend/`이다.

## 1. 이번 단계에서 만드는 것

React가 `POST /api/estimates/`로 보낸 방과 선택 가구를 검증하고, 성공한 이미지·가구 정책을 조회한 뒤 차량과 금액을 계산해 견적 전체를 저장한다. `EstimateResponse`를 `ApiResponse`에 담아 HTTP 201로 반환한다.

```text
React → EstimateController → EstimateService
                              ├─ 요청·이미지·가구·정책 검증
                              ├─ Kakao 거리 조회 (도착지 입력 시)
                              ├─ 가구 포장 크기·평균 박스 수·CBM 계산
                              ├─ 3D 적재로 차량 조합 확정
                              ├─ 기본·접근·거리·특수 비용 계산
                              └─ EstimatePersistenceService: 한 트랜잭션으로 저장
                                  ├─ 견적·방·항목·차량·가격 상세
                                  └─ 연결된 성공 이미지 만료 시각 연장
```

거리 API 호출과 계산이 끝난 뒤 저장 트랜잭션을 연다. 저장 중 어느 행에서든 실패하면 견적 관련 행과 이미지 만료 시각 변경이 함께 롤백되어야 한다. `Estimate.expiresAt`은 생성 시각에서 24시간 뒤이며, 연결 이미지의 만료 시각은 기존 값과 견적 만료 시각 중 늦은 값이다. 도착지가 미정이면 거리·도착지 접근 비용을 계산하지 않은 최소 예상 금액으로 표시한다. 도착지가 있는데 거리 조회가 실패하면 거리를 0으로 대체하지 않고 계산 불가 오류를 반환한다.

### 견적 요청 한 번의 최종 처리 순서

`요청 검증 → 이미지·가구·박스·차량 정책 확인 → 도착지 거리 조회 → 가구 포장 크기·평균 박스 수·총 CBM 계산 → 3D 적재·차량 조합 확정 → 기본·출발지/도착지 접근(사다리차·계단)·거리·특수 가구 비용 합산 → 견적 전체와 이미지 만료 시각을 한 트랜잭션으로 저장 → 201 응답`

1. JSON 형식과 필수 필드, 방/가구 목록, 도착지 조건을 검증한다.
2. 각 `vision_image_id`가 성공 상태이고 유효한 이미지인지 확인한다. 선택한 가구 ID와 필요한 정책 행도 조회한다.
3. 도착지가 입력된 요청은 출발지부터 도착지까지의 거리를 조회한다.
4. 각 가구의 입력 크기를 정책과 대조하고 포장 크기 스냅샷을 만든다. 평수 구간의 **평균** 박스 수를 더해 총 CBM을 구한다.
5. [정책의 차량 후보 순서](../../04-estimate-policy.md#3-차량-선정과-3d-적재)에 따라 실제 3D 배치를 시도하고 가능한 첫 차량 조합을 고른다. 화면의 3D 배치와 추천 차량은 같은 결과를 사용한다.
6. 확정된 차량 조합과 이사 종류로 기본 요금을 찾고 출발지·도착지 접근, 거리, 특수 가구 비용을 더한다.
7. 계산 결과가 모두 준비되면 견적·방·항목·차량 계획·가격·상세 내역을 저장하고 응답을 만든다.

## 2. HTTP 요청 계약을 고정한다

`frontend/src/store/estimateStore.js`의 `calculateResult()`가 현재 화면의 실제 요청을 만든다. `frontend/src/services/estimatePayload.js`에도 생성 함수가 있으므로 화면 연결 때 호출 경로를 하나로 정리한다. 기존 화면의 `snake_case` 필드명을 유지한다. `sort_order`는 화면에 보이는 방 순서대로 1부터 매긴다.

```json
{
  "move_type": "PACKING",
  "area": 15,
  "origin_address": "서울특별시 강남구 테헤란로 1",
  "origin_floor": 3,
  "origin_has_elevator": true,
  "origin_use_ladder": false,
  "dest_address": "서울특별시 송파구 올림픽로 1",
  "dest_floor": 5,
  "dest_has_elevator": true,
  "dest_use_ladder": false,
  "rooms": [
    {
      "vision_image_id": 21,
      "sort_order": 1,
      "items": [
        {
          "furniture_id": 7,
          "size_cm": { "width_cm": 190, "depth_cm": 95, "height_cm": 83 },
          "needs_disassembly": false
        }
      ]
    }
  ]
}
```

`move_type`은 `GENERAL` 또는 `PACKING`이다. `size_cm`은 `width_cm`, `depth_cm`, `height_cm`을 사용한다. 현재 화면의 `calculateResult()`와 별도 `estimatePayload.js`는 `w_cm`, `d_cm`, `h_cm`을 만들고 있으므로 화면 연결 단계에서 실제 사용하는 요청 생성 경로의 세 키를 바꿔야 한다. 도착지가 미정이면 네 `dest_*` 값을 모두 `null`로 보내고, 입력했다면 주소·층·두 불리언 값을 모두 보낸다. 별도 `dest_unknown` 필드는 요청 계약에 넣지 않는다. Django도 도착지 주소의 유무로 이 상태를 구분한다. 방과 방마다 선택 가구가 하나 이상 있어야 한다. `vision_image_id`가 없는 방이나 선택 가구가 없는 방을 화면에서 조용히 제외해 빈 요청을 보내지 않도록 화면 검증도 추가한다. 서버는 동일 이미지 ID, 동일 `sort_order`, 누락·잘못된 크기를 다시 검사한다. 화면의 직접 추가는 정책 목록에서 가구를 선택하므로 해당 항목에도 `furniture_id`가 있다. 클라이언트가 보낸 ID는 가격이나 적재 정책의 근거가 아니라 조회 키다. 이름·포장 여유·적재 가능 여부·요금은 서버 정책에서 읽는다.

Django의 입력 serializer는 `furniture_id`의 누락·`null`을 형식상 허용하지만, 견적 생성 Service는 ID가 없는 항목의 가구를 찾지 못해 거절한다. 따라서 실제로 생성되는 견적의 각 항목에는 유효한 정책 가구 ID가 필요하다. 정책에 없는 자유 입력 가구를 지원하려면 이름·크기뿐 아니라 회전·적재·요금 규칙까지 별도로 정의해야 한다. 현재 요청 DTO에는 그 입력 계약을 추가하지 않는다.

성공 응답의 바깥 형식은 다음과 같다. `summary`, `rooms`, `pricing`의 상세 필드는 계산 결과와 화면 표시 항목을 구현할 때 함께 채운다.

```json
{
  "success": true,
  "data": {
    "estimate_id": 65,
    "summary": {},
    "rooms": [],
    "pricing": {}
  }
}
```

Controller는 `EstimateResponse`를 `ApiResponse.success(response)`로 감싸고 HTTP 201을 반환한다. 화면의 `estimateApi.js`는 Axios 응답의 `res.data.data`를 반환하도록 맞춘다. 이 변경은 응답 DTO와 함께 연결한다.

## 3. 파일 작성 순서

| 순서 | 파일 또는 작업 | 확인할 것 |
| --- | --- | --- |
| 1 | `dto/request/EstimateSizeRequest.java`, `EstimateItemRequest.java`, `EstimateRoomRequest.java`, `EstimateCreateRequest.java` | JSON 이름과 기본 Bean Validation |
| 2 | `service/EstimateRequestValidator.java` | 도착지 조건, 중복 이미지·방 순서, 요청 목록 |
| 3 | 이미지·가구·박스·차량 규격 조회용 Repository와 Service | 유효하지 않은 참조는 저장 전에 거절 |
| 4 | Kakao 거리 Client | 도착지 미정과 조회 실패를 구분 |
| 5 | 크기·평균 박스·CBM 계산 Service | 정책 값으로 스냅샷 계산 |
| 6 | 3D 적재·차량 조합 Service | 후보 순서와 실제 배치 결과 일치 |
| 7 | 가격 계산 Service | 기본·접근·거리·특수 요금 상세 |
| 8 | `EstimatePersistenceService`와 Entity 생성 메서드 | 견적 전체와 이미지 만료 시각을 한 트랜잭션으로 기록 |
| 9 | `EstimateResponse`, `EstimateService`, `EstimateController` | 201, 응답 필드, React 연결 |

1~2번은 아래 코드대로 작성한다. 이 코드만 작성한 상태에서는 아직 Controller가 연결되지 않는다. 컴파일은 남아 있는 견적 관련 파일과 DTO의 호환 관계도 영향을 주므로, 요청 DTO를 교체한 뒤 기존 호출부의 컴파일 오류를 확인하고 각 후속 단계를 이어서 작성한다.

## 4. 요청 DTO 네 파일을 작성한다

Jackson은 `@JsonProperty` 이름으로 JSON 값을 Java 필드에 넣는다. Lombok의 getter/setter와 기본 생성자가 역직렬화에 필요하다. 중첩 목록에는 `@Valid`를 붙여 방과 가구의 제약도 검사한다. DTO 제약은 값 하나의 형식만 담당하고, 여러 필드 사이의 관계는 다음 절의 Validator가 담당한다.

### 4.1 `dto/request/EstimateSizeRequest.java`

```java
package com.zimpic.backend.dto.request;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @NoArgsConstructor
public class EstimateSizeRequest {
    @NotNull @Positive
    @JsonProperty("width_cm")
    private BigDecimal widthCm;

    @NotNull @Positive
    @JsonProperty("depth_cm")
    private BigDecimal depthCm;

    @NotNull @Positive
    @JsonProperty("height_cm")
    private BigDecimal heightCm;
}
```

`BigDecimal`을 쓰면 입력 치수를 소수로 받아도 계산 과정에서 이진 부동소수점 오차를 줄일 수 있다. 최종 계산에서 반올림 자리수는 각 정책 계산 Service가 명시한다.

### 4.2 `dto/request/EstimateItemRequest.java`

```java
package com.zimpic.backend.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @NoArgsConstructor
public class EstimateItemRequest {
    @NotNull @Positive
    @JsonProperty("furniture_id")
    private Long furnitureId;

    @Valid @NotNull
    @JsonProperty("size_cm")
    private EstimateSizeRequest sizeCm;

    @NotNull
    @JsonProperty("needs_disassembly")
    private Boolean needsDisassembly;
}
```

불리언에 `Boolean`을 사용한 이유는 `false`와 필드 누락을 구별하기 위해서다. DTO가 통과한 뒤에는 정책에서 허용하는 크기와 분해 옵션인지 별도로 검사한다.

### 4.3 `dto/request/EstimateRoomRequest.java`

```java
package com.zimpic.backend.dto.request;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @NoArgsConstructor
public class EstimateRoomRequest {
    @NotNull @Positive
    @JsonProperty("vision_image_id")
    private Long visionImageId;

    @NotNull @Positive
    @JsonProperty("sort_order")
    private Integer sortOrder;

    @Valid @NotEmpty
    private List<@NotNull EstimateItemRequest> items;
}
```

### 4.4 `dto/request/EstimateCreateRequest.java`

```java
package com.zimpic.backend.dto.request;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.zimpic.backend.entity.type.MoveType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @NoArgsConstructor
public class EstimateCreateRequest {
    @NotNull
    @JsonProperty("move_type")
    private MoveType moveType;

    @NotNull @Min(1)
    private Integer area;

    @NotBlank
    @JsonProperty("origin_address")
    private String originAddress;

    @NotNull @Min(0)
    @JsonProperty("origin_floor")
    private Integer originFloor;

    @NotNull
    @JsonProperty("origin_has_elevator")
    private Boolean originHasElevator;

    @NotNull
    @JsonProperty("origin_use_ladder")
    private Boolean originUseLadder;

    @JsonProperty("dest_address")
    private String destAddress;

    @Min(0)
    @JsonProperty("dest_floor")
    private Integer destFloor;

    @JsonProperty("dest_has_elevator")
    private Boolean destHasElevator;

    @JsonProperty("dest_use_ladder")
    private Boolean destUseLadder;

    @Valid @NotEmpty
    private List<@NotNull EstimateRoomRequest> rooms;
}
```

`origin_floor`와 `dest_floor`는 Django 요청과 같이 0 이상을 허용한다. 0층이 접근 요금에 어떤 의미인지 가격 계산 단계에서 확인한다.

## 5. 요청 전체의 관계를 검증한다

`service/EstimateRequestValidator.java`를 작성한다. Bean Validation은 `rooms`가 비었는지는 확인하지만, 두 방이 같은 이미지나 같은 순서 번호를 쓰는지는 알 수 없다. 도착지 미정 규칙도 이 클래스에서 한 번에 검사한다. 오류는 기존 공통 `BusinessException`과 `ErrorCode.INVALID_REQUEST`로 반환한다.

```java
package com.zimpic.backend.service;

import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.zimpic.backend.dto.request.EstimateCreateRequest;
import com.zimpic.backend.dto.request.EstimateRoomRequest;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

@Component
public class EstimateRequestValidator {
    public void validate(EstimateCreateRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "견적 요청이 비어 있습니다.");
        }

        if (request.getDestAddress() == null) {
            if (request.getDestFloor() != null || request.getDestHasElevator() != null
                    || request.getDestUseLadder() != null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "도착지 미정이면 도착지 정보를 비워 주세요.");
            }
        } else {
            if (request.getDestAddress().isBlank()
                    || request.getDestFloor() == null || request.getDestFloor() < 0
                    || request.getDestHasElevator() == null || request.getDestUseLadder() == null) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "도착지 주소, 층, 엘리베이터와 사다리차 여부를 입력해 주세요.");
            }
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
```

Controller에서 `@Valid @RequestBody EstimateCreateRequest`로 받은 뒤 Service의 맨 앞에서 `estimateRequestValidator.validate(request)`를 호출한다. `@Valid`가 중첩 DTO의 누락·음수 값을 먼저 거절하고, 위 검증기는 필드 간 관계를 확인한다. 이후 이미지가 만료되었는지, 이미지의 성공 여부와 가구·정책 ID가 실제로 존재하는지는 DB 조회 단계에서 검사한다. 이 단계 이전에는 DB에 견적 행을 만들지 않는다.

### 이 단계에서 확인할 입력 사례

| 요청 | 기대 결과 |
| --- | --- |
| 위 예시와 같이 도착지와 한 방·한 가구가 모두 있음 | 요청 검증 통과 |
| 네 `dest_*`가 모두 `null` | 요청 검증 통과, 거리 조회 생략 대상 |
| `dest_address`가 있는데 `dest_floor` 누락 | 400 `INVALID_REQUEST` |
| `dest_address=null`인데 도착지 엘리베이터 값만 있음 | 400 `INVALID_REQUEST` |
| 같은 `vision_image_id` 또는 `sort_order`를 두 번 사용 | 400 `INVALID_REQUEST` |
| `rooms=[]` 또는 방의 `items=[]` | 400 `INVALID_REQUEST` |
| `size_cm.width_cm=0` 또는 `furniture_id=null` | Bean Validation 400 |

## 6. 저장 전에 이미지·가구·기본 정책을 조회한다

요청의 ID와 평수로 필요한 데이터를 한 번씩 조회한다. 이 단계에서 준비할 데이터는 `VisionImage`, `Furniture`, `BoxRule`, 활성 `TruckSpec`이다. 같은 가구를 여러 번 선택할 수 있으므로 가구 ID는 조회할 때만 중복을 제거하고, 견적 항목은 요청의 개수만큼 그대로 유지한다. 조회가 끝나기 전에는 `Estimate`를 저장하지 않는다.

`VisionImage`는 성공한 추론에서 생성된 행이고 실패는 별도 `VisionLog`에 남는다. 따라서 이미지 ID가 없거나 만료되었으면 견적에 사용하지 않는다. 이미지에 탐지가 0개여도 사용자가 정책 가구를 직접 추가해 선택했다면 견적을 진행할 수 있다. 선택한 `furniture_id`가 실제 정책 가구를 가리키는지는 별도로 확인한다. 탐지 결과에 있던 가구만 고르도록 제한하지 않는다.

### 6.1 정책 Repository 두 파일을 만든다

`repository/BoxRuleRepository.java`는 **요청 평수 하나**를 받아 `area_min_py <= 평수 <= area_max_py`인 활성 행을 찾는다. 예를 들어 15평이면 `13~16평` 행을 가져오고, 그 행의 `boxes_min=18`, `boxes_max=30`, `boxes_avg=24`를 사용한다. `area_min_py`·`area_max_py`는 행을 찾는 평수 범위이고, `boxes_min`·`boxes_max`·`boxes_avg`는 찾은 행에 저장된 박스 개수다.

```java
package com.zimpic.backend.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.zimpic.backend.entity.BoxRule;

public interface BoxRuleRepository extends JpaRepository<BoxRule, Long> {
    // 요청 평수가 포함된 활성 박스 규칙 한 건을 조회한다.
    @Query("select b from BoxRule b where b.active = true "
        + "and b.areaMinPy <= :area and b.areaMaxPy >= :area")
    Optional<BoxRule> findActiveByArea(@Param("area") Integer area);
}
```

현재 seed의 평수 구간은 서로 겹치지 않으므로 요청 평수에 해당하는 박스 규칙은 한 행이다. 없을 수 있는 경우를 표현하기 위해 `Optional<BoxRule>`로 받는다. 차량·금액 계산에는 `boxesAvg`를 사용하고, `boxesMin`과 `boxesMax`는 결과 화면의 참고 범위다.

`repository/TruckSpecRepository.java`는 활성 차량 규격을 가져온다. 차량 후보 순서는 DB ID가 아니라 정책에 적힌 `1T → 2.5T → 5T → 복수 차량` 순서로 적재 Service에서 정한다.

```java
package com.zimpic.backend.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.zimpic.backend.entity.TruckSpec;

public interface TruckSpecRepository extends JpaRepository<TruckSpec, Long> {
    // 적재 후보로 사용할 활성 차량 규격을 모두 조회한다.
    List<TruckSpec> findByActiveTrue();
}
```

기존 `VisionImageRepository`와 `FurnitureRepository`에는 `JpaRepository`가 제공하는 `findAllById(ids)`를 사용하므로 조회 메서드를 추가하지 않는다.

### 6.2 조회 결과를 담는 `service/EstimatePreparedData.java`

계산 Service가 요청의 ID를 다시 조회하지 않도록 확인한 데이터만 묶어 전달한다. 정책 Entity의 값을 여기서 변경하지 않는다.

```java
package com.zimpic.backend.service;

import java.util.List;
import java.util.Map;

import com.zimpic.backend.entity.BoxRule;
import com.zimpic.backend.entity.Furniture;
import com.zimpic.backend.entity.TruckSpec;
import com.zimpic.backend.entity.VisionImage;

import lombok.Getter;

/** 견적 계산 전에 조회한 이미지·가구·박스·차량 데이터를 한 요청 동안 전달한다. */
@Getter
public class EstimatePreparedData {
    private final Map<Long, VisionImage> imagesById;
    private final Map<Long, Furniture> furnitureById;
    private final BoxRule boxRule;
    private final List<TruckSpec> truckSpecs;

    // 조회 결과를 받아 계산 단계에 전달할 데이터 묶음을 만든다.
    public EstimatePreparedData(
        Map<Long, VisionImage> imagesById,
        Map<Long, Furniture> furnitureById,
        BoxRule boxRule,
        List<TruckSpec> truckSpecs
    ) {
        this.imagesById = Map.copyOf(imagesById);
        this.furnitureById = Map.copyOf(furnitureById);
        this.boxRule = boxRule;
        this.truckSpecs = List.copyOf(truckSpecs);
    }
}
```

### 6.3 `service/EstimatePreparationService.java`를 작성한다

이미지 만료 기준 시각은 조회를 시작할 때 한 번만 만든다. `findAllById`의 반환 순서는 요청 순서와 무관하므로 ID를 키로 하는 Map으로 바꾼 뒤 요청의 각 방·가구를 검사한다. 가구 ID가 없는 요청은 앞 단계의 DTO 검증에서 거절한다.

```java
package com.zimpic.backend.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

/** 견적 계산 전에 이미지, 가구, 박스 규칙과 차량 규격을 확인하는 서비스. */
@Service
public class EstimatePreparationService {
    private final VisionImageRepository imageRepository;
    private final FurnitureRepository furnitureRepository;
    private final BoxRuleRepository boxRuleRepository;
    private final TruckSpecRepository truckSpecRepository;

    // 필요한 Repository를 생성자로 받아 조회 책임을 이 서비스에 모은다.
    public EstimatePreparationService(
        VisionImageRepository imageRepository,
        FurnitureRepository furnitureRepository,
        BoxRuleRepository boxRuleRepository,
        TruckSpecRepository truckSpecRepository
    ) {
        this.imageRepository = imageRepository;
        this.furnitureRepository = furnitureRepository;
        this.boxRuleRepository = boxRuleRepository;
        this.truckSpecRepository = truckSpecRepository;
    }

    /** 요청의 이미지·가구·박스 규칙·차량 규격을 조회하고 유효성을 확인한다. */
    @Transactional(readOnly = true)
    public EstimatePreparedData load(EstimateCreateRequest request) {
        Instant now = Instant.now();
        // 요청에 있는 방들의 사진을 한번만 조회해 가져오기 위한 ID 수집
        Set<Long> imageIds = request.getRooms().stream()
            .map(EstimateRoomRequest::getVisionImageId)
            .collect(Collectors.toSet());
        // 요청에 있는 방들의 가구를 한번만 조회해서 가구 정책 정보를 가져오기 위한 ID 수집
        Set<Long> furnitureIds = request.getRooms().stream()
            .flatMap(room -> room.getItems().stream())
            .map(EstimateItemRequest::getFurnitureId)
            .collect(Collectors.toSet());

        // 요청 이미지가 실제로 존재하고 아직 만료되지 않았는지 확인한다.
        Map<Long, VisionImage> imagesById = new HashMap<>();
        Iterable<VisionImage> foundImages = imageRepository.findAllById(imageIds);
        for (VisionImage image : foundImages) {
            imagesById.put(image.getId(), image);
        }
        for (Long id : imageIds) {
            VisionImage image = imagesById.get(id);
            if (image == null) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "견적에 사용할 이미지를 찾을 수 없습니다.");
            }
            if (image.getExpiresAt() == null || !image.getExpiresAt().isAfter(now)) {
                throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "만료된 이미지입니다. 이미지를 다시 분석해 주세요.");
            }
            if (image.getImage() == null || image.getImage().isBlank()) {
                throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "이미지 저장 정보를 확인할 수 없습니다.");
            }
        }

        // 선택한 가구 ID가 모두 정책 가구를 가리키는지 확인한다.
        Map<Long, Furniture> furnitureById = new HashMap<>();
        Iterable<Furniture> foundFurniture = furnitureRepository.findAllById(furnitureIds);
        for (Furniture furniture : foundFurniture) {
            furnitureById.put(furniture.getId(), furniture);
        }
        for (Long id : furnitureIds) {
            if (!furnitureById.containsKey(id)) {
                throw new BusinessException(ErrorCode.FURNITURE_NOT_FOUND, "선택한 가구 정보를 찾을 수 없습니다.");
            }
        }

        // 요청 평수에 해당하는 박스 규칙 한 건을 읽는다.
        BoxRule boxRule = boxRuleRepository.findActiveByArea(request.getArea())
            .orElseThrow(() -> new BusinessException(
                ErrorCode.BUSINESS_RULE_VIOLATION, "평수에 맞는 박스 정책을 확인할 수 없습니다."));

        // 활성 차량 규격을 모아 이후 적재 계산에 전달한다.
        List<TruckSpec> truckSpecs = truckSpecRepository.findByActiveTrue();
        if (truckSpecs.isEmpty()) {
            throw new BusinessException(ErrorCode.BUSINESS_RULE_VIOLATION, "사용 가능한 차량 규격이 없습니다.");
        }

        return new EstimatePreparedData(
            imagesById, furnitureById, boxRule, truckSpecs);
    }
}
```

이 단계에서는 `EstimatePreparationService.load(request)`를 독립적으로 작성하고 검증한다. 전체 계산 흐름을 작성할 때 `EstimateService.create()`의 요청 검증 바로 다음에 `EstimatePreparedData prepared = estimatePreparationService.load(request);`를 연결한다. 지금 `EstimatePersistenceService`는 기본 견적 행만 저장하므로, 조회 결과를 무시한 채 현재 저장 호출을 실행하면 미완성 견적이 생긴다. 거리·적재·요금 계산 결과가 준비되면 `EstimatePersistenceService`의 입력을 그 결과로 바꿔 한 번에 저장한다.

이 단계의 조회 트랜잭션은 조회가 끝나면 닫힌다. 따라서 이후 계산에서 Entity의 지연 로딩 관계를 새로 탐색하지 말고 여기서 명시적으로 읽어 전달한다. `FurnitureRotation`은 가구 스냅샷과 적재 규칙을 작성하는 단계에서 조회한다. `BasePrice`와 거리·사다리차·계단·특수 요금 정책은 차량 구성과 거리 등 계산 조건이 확정된 다음 조회한다. 이미지의 만료 시각은 조회 뒤 계산하는 동안 지나갈 수도 있으므로, 최종 저장 트랜잭션에서 다시 확인하고 같은 트랜잭션으로 연장한다.

### 6.4 다음 입력으로 확인한다

| 조건 | 기대 결과 |
| --- | --- |
| Vision 응답에서 받은 유효한 이미지 ID, 존재하는 가구 ID, 활성 박스·차량 정책 | 참조 데이터 조회 성공, DB 쓰기 없음 |
| 존재하지 않는 이미지 ID | 404 `RESOURCE_NOT_FOUND` |
| 만료 시각이 현재와 같거나 지난 이미지 | 422 `BUSINESS_RULE_VIOLATION` |
| 존재하지 않는 가구 ID | 404 `FURNITURE_NOT_FOUND` |
| 평수에 맞는 활성 박스 규칙이 없음 | 422 `BUSINESS_RULE_VIOLATION` |
| 활성 차량 규격이 없음 | 422 `BUSINESS_RULE_VIOLATION` |

실제 HTTP 404·422 확인은 Controller와 계산·저장 흐름을 연결한 뒤에 한다. 이 단계에서는 `EstimatePreparationService`를 직접 호출해 예외 코드와 **견적 행이 생성되지 않았음**을 확인한다.

## 7. Kakao 거리 조회 Client (파일표 4번)

도착지 주소가 있는 요청에서 출발지~도착지 자동차 이동 거리(km)를 구한다. 기존 Django `backend/estimates/services/distance.py`를 그대로 옮기되, **실패 처리 정책만 바꾼다.**

### 7.1 Django 현재 동작과 바꾸는 점

Django는 Kakao API 두 종류를 순서대로 호출한다.

1. **주소 → 좌표** (`geocode_address`): `GET https://dapi.kakao.com/v2/local/search/address.json?query={주소}`, 헤더 `Authorization: KakaoAK {키}`. 응답 `documents[0].x`(경도)·`y`(위도)를 쓴다. `documents`가 비면 `None`.
2. **좌표 → 거리** (`directions_distance_m`): `GET https://apis-navi.kakaomobility.com/v1/directions?origin={x},{y}&destination={x},{y}&priority=DISTANCE`, 같은 헤더. 응답 `routes[0].summary.distance`(미터).
3. `calculate_distance_km` = `round(미터 / 1000, 2)` km. 두 API 모두 timeout 5초.

| 항목 | Django | Spring 이전 방향 |
| --- | --- | --- |
| 도착지 미정 | `distance_km = 0.0` | 거리 조회를 **호출하지 않는다**. 거리·도착지 접근 비용 없이 최소 예상 금액으로 표시한다. |
| 도착지 있는데 geocode 결과 없음·경로 없음 | `DistanceError` → `0.0`으로 대체 | `DISTANCE_CALCULATION_FAILED`로 **계산 불가** 오류. 0으로 덮지 않는다. |
| 연결 실패·타임아웃 | `DistanceError` → `0.0` | `YoloClient`와 같이 `EXTERNAL_API_TIMEOUT`(504)·`EXTERNAL_API_BAD_RESPONSE`(502). |

즉 "도착지 미정"과 "거리 산출 실패"를 구분하는 책임은 **호출부(`EstimateService`)**에 있고, 거리 조회를 호출했는데 결과를 못 만들면 Client가 예외를 던진다.

### 7.2 설정값 — 의존성·`.env`·`application.properties`

Kakao REST 키는 코드나 리포지토리에 넣지 않고 `.env`로만 주입한다. Django는 `python-dotenv`가 `.env`를 읽지만, **Spring Boot는 `.env`를 기본으로 읽지 않는다.** `application.properties`의 `${KAKAO_REST_API_KEY:}`는 OS 환경변수·JVM 프로퍼티를 읽는 문법이라, `.env`를 쓰려면 로더 의존성이 필요하다.

**1) 의존성 — `build.gradle`**

Spring Boot 4는 `EnvironmentPostProcessor` 패키지가 바뀌어 구버전 `spring-dotenv`가 맞지 않는다. Boot 4 전용 아티팩트를 쓴다.

```gradle
implementation 'me.paulschwarz:springboot4-dotenv:5.1.0'
```

**2) `.env` 위치 — `spring-backend/.env`**

로더는 **실행 작업 디렉터리**에서 `.env`를 찾는다. `bootRun`·IDE 모두 모듈 루트(`spring-backend/`)가 작업 디렉터리이므로 파일은 그 안에 둔다. 루트 `.gitignore`의 `.env` 패턴이 하위 폴더까지 무시하므로 커밋되지 않는다.

```text
spring-backend/.env
```

```env
KAKAO_REST_API_KEY=발급받은_실제_키
```

**3) `application.properties`**

```properties
# Kakao distance
kakao.rest-api-key=${KAKAO_REST_API_KEY:}
kakao.geocode-url=https://dapi.kakao.com/v2/local/search/address.json
kakao.directions-url=https://apis-navi.kakaomobility.com/v1/directions
kakao.connect-timeout=${KAKAO_CONNECT_TIMEOUT:3s}
kakao.read-timeout=${KAKAO_READ_TIMEOUT:5s}
```

의존성을 추가하면 `${KAKAO_REST_API_KEY:}`가 `.env`의 `KAKAO_REST_API_KEY`를 읽는다. `read-timeout`은 Django의 `timeout=5`에 맞춰 5초로 둔다. dotenv 의존성은 Kakao만의 설정이 아니라 프로젝트 전역 1회 설정이므로, 이미 추가되어 있으면 다시 넣지 않는다.

### 7.3 오류 코드 — `exception/ErrorCode.java`

비지니스 오류 구역에 한 줄 추가한다. 주소를 좌표로 바꾸지 못하거나 경로가 없을 때 쓰는, 입력 때문에 계산이 불가능한 상황이므로 422다.

```java
DISTANCE_CALCULATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT, "출발지와 도착지 사이의 거리를 계산할 수 없습니다."),
```

### 7.4 RestClient 설정 — `client/kakao/KakaoClientConfig.java`

`YoloClientConfig`와 같은 방식이다. 단 Kakao는 geocode와 directions의 **호스트가 서로 달라** `baseUrl`을 고정하지 못하므로, 타임아웃만 설정한 `RestClient`를 만들고 호출할 때 전체 URL을 지정한다.

```java
package com.zimpic.backend.client.kakao;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class KakaoClientConfig {

  @Bean
  public RestClient kakaoRestClient(
      RestClient.Builder builder,
      @Value("${kakao.rest-api-key}") String restApiKey,
      @Value("${kakao.connect-timeout}") Duration connectTimeout,
      @Value("${kakao.read-timeout}") Duration readTimeout
  ) {
    HttpClientSettings settings = HttpClientSettings.defaults()
        .withTimeouts(connectTimeout, readTimeout);
    ClientHttpRequestFactory requestFactory =
        ClientHttpRequestFactoryBuilder.simple().build(settings);

    // 모든 Kakao 요청 공통 인증 헤더를 기본값으로 둔다.
    return builder
        .defaultHeader("Authorization", "KakaoAK " + restApiKey)
        .requestFactory(requestFactory)
        .build();
  }
}
```

### 7.5 응답 DTO 두 파일 — `client/kakao/dto/`

Kakao 응답에서 **우리가 쓰는 필드만** 매핑하고 나머지는 무시한다. 좌표 `x`·`y`는 응답에서 문자열로 오고, directions 파라미터에도 `"x,y"` 문자열로 그대로 넘기므로 `String`으로 받는다.

`KakaoAddressResponse.java` (주소 검색):

```java
package com.zimpic.backend.client.kakao.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter @NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class KakaoAddressResponse {
    private List<Document> documents;

    @Getter @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Document {
        @JsonProperty("x")
        private String x; // 경도(longitude)
        @JsonProperty("y")
        private String y; // 위도(latitude)
    }
}
```

`KakaoDirectionsResponse.java` (길찾기):

```java
package com.zimpic.backend.client.kakao.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter @NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class KakaoDirectionsResponse {
    private List<Route> routes;

    @Getter @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Route {
        private Summary summary;
    }

    @Getter @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Summary {
        @JsonProperty("distance")
        private Long distanceMeters;
    }
}
```

### 7.6 Client — `client/kakao/KakaoDistanceClient.java`

Django의 `geocode_address` → `directions_distance_m` → `calculate_distance_km` 흐름을 메서드 셋으로 옮긴다. 연결 예외 변환(`convertConnectionException`, `hasTimeoutCause`)은 `YoloClient`와 같은 패턴을 쓴다. 거리는 다른 계산과 맞춰 `BigDecimal`(소수 2자리, `HALF_UP`)로 반환한다.

```java
package com.zimpic.backend.client.kakao;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import com.zimpic.backend.client.kakao.dto.KakaoAddressResponse;
import com.zimpic.backend.client.kakao.dto.KakaoDirectionsResponse;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class KakaoDistanceClient {

  private final RestClient kakaoRestClient;
  private final String geocodeUrl;
  private final String directionsUrl;

  public KakaoDistanceClient(
      RestClient kakaoRestClient,
      @Value("${kakao.geocode-url}") String geocodeUrl,
      @Value("${kakao.directions-url}") String directionsUrl
  ) {
    this.kakaoRestClient = kakaoRestClient;
    this.geocodeUrl = geocodeUrl;
    this.directionsUrl = directionsUrl;
  }

  /** 출발지·도착지 주소로 자동차 이동 거리(km)를 구한다. 실패하면 예외를 던진다. */
  public BigDecimal calculateDistanceKm(String originAddress, String destAddress) {
    KakaoAddressResponse.Document origin = geocode(originAddress);
    KakaoAddressResponse.Document dest = geocode(destAddress);
    long meters = directionsDistanceMeters(origin, dest);
    return BigDecimal.valueOf(meters)
        .divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP);
  }

  // 주소 하나를 좌표로 바꾼다. 결과가 없으면 계산 불가 오류.
  private KakaoAddressResponse.Document geocode(String address) {
    try {
      String uri = UriComponentsBuilder.fromUriString(geocodeUrl)
          .queryParam("query", address)
          .build().toUriString();

      KakaoAddressResponse response = kakaoRestClient
          .get().uri(uri)
          .retrieve()
          .body(KakaoAddressResponse.class);

      List<KakaoAddressResponse.Document> docs =
          response == null ? null : response.getDocuments();
      if (docs == null || docs.isEmpty()) {
        throw new BusinessException(ErrorCode.DISTANCE_CALCULATION_FAILED,
            "주소를 좌표로 변환할 수 없습니다.");
      }
      return docs.get(0); // 첫 결과 사용 (Django와 동일)

    } catch (ResourceAccessException exception) {
      throw convertConnectionException(exception);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.EXTERNAL_API_BAD_RESPONSE, exception);
    }
  }

  // 두 좌표의 자동차 최단거리(m)를 구한다. 경로가 없으면 계산 불가 오류.
  private long directionsDistanceMeters(
      KakaoAddressResponse.Document origin,
      KakaoAddressResponse.Document dest
  ) {
    try {
      String uri = UriComponentsBuilder.fromUriString(directionsUrl)
          .queryParam("origin", origin.getX() + "," + origin.getY())
          .queryParam("destination", dest.getX() + "," + dest.getY())
          .queryParam("priority", "DISTANCE")
          .build().toUriString();

      KakaoDirectionsResponse response = kakaoRestClient
          .get().uri(uri)
          .retrieve()
          .body(KakaoDirectionsResponse.class);

      Long meters = extractDistanceMeters(response);
      if (meters == null) {
        throw new BusinessException(ErrorCode.DISTANCE_CALCULATION_FAILED,
            "경로를 찾을 수 없습니다.");
      }
      return meters;

    } catch (ResourceAccessException exception) {
      throw convertConnectionException(exception);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.EXTERNAL_API_BAD_RESPONSE, exception);
    }
  }

  private Long extractDistanceMeters(KakaoDirectionsResponse response) {
    if (response == null || response.getRoutes() == null || response.getRoutes().isEmpty()) {
      return null;
    }
    KakaoDirectionsResponse.Route route = response.getRoutes().get(0);
    if (route.getSummary() == null) {
      return null;
    }
    return route.getSummary().getDistanceMeters();
  }

  private BusinessException convertConnectionException(ResourceAccessException exception) {
    if (hasTimeoutCause(exception)) {
      return new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT);
    }
    return new BusinessException(ErrorCode.EXTERNAL_API_BAD_RESPONSE);
  }

  private boolean hasTimeoutCause(Throwable throwable) {
    Throwable cause = throwable;
    while (cause != null) {
      if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
        return true;
      }
      cause = cause.getCause();
    }
    return false;
  }
}
```

### 7.7 호출부 — 거리 조회를 부르는 위치

`KakaoDistanceClient`는 **거리 계산 흐름을 짤 때** `EstimateService`에서 호출한다. 이번 파일 작성 단계에서는 Client만 만들고, 아래 분기 규칙만 기억해 둔다.

```text
도착지 주소 없음(null/공백)         → 거리 조회 안 함. distanceKm = null (거리·도착지 접근 비용 제외)
도착지 주소 있음                    → distanceKm = kakaoDistanceClient.calculateDistanceKm(origin, dest)
                                      실패 시 예외 그대로 전파 (0으로 대체 금지)
```

도착지 미정 여부는 이미 `EstimateRequestValidator`가 `dest_address`의 유무로 걸러 두었다. 따라서 Service는 "도착지 주소가 있으면 호출"만 하면 되고, Client는 결과를 못 만들면 예외를 던진다. Django처럼 `try/except`로 `0.0`을 넣지 않는다.

### 7.8 다음 입력으로 확인한다

| 조건 | 기대 결과 |
| --- | --- |
| 유효한 출발·도착 주소 | 거리(km) 반환, 소수 2자리 |
| geocode 결과 없는 주소 | 422 `DISTANCE_CALCULATION_FAILED` |
| 경로(`routes`)가 빈 응답 | 422 `DISTANCE_CALCULATION_FAILED` |
| Kakao 연결 실패 | 502 `EXTERNAL_API_BAD_RESPONSE` |
| Kakao 응답 지연(타임아웃) | 504 `EXTERNAL_API_TIMEOUT` |

Client 단독 검증은 Kakao 응답을 가짜로 돌려주는 테스트(`MockRestServiceServer` 등)로 하거나, 실제 키를 넣고 수동 호출로 확인한다. 거리 조회가 견적 흐름에 들어가는 연결은 **파일표 5~9번**을 작성하며 이어 붙인다.
