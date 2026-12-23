# 상세가이드 4-2. Vision 기능 이전

> [상세가이드 4의 14번](04-spring-boot.md#14-fastapi-추론-api-호출)을 완료한 다음 진행한다. [15번의 전체 흐름](04-spring-boot.md#15-vision-기능-이전)을 먼저 읽고, 이 문서의 순서대로 Vision 기능에 필요한 파일을 작성한다. 프론트 연결은 마지막 단계에서 확인한다.

## 1. 이번 단계에서 만드는 것

React의 `POST /api/vision/` multipart 요청을 Spring Boot가 받고, 이미지 저장 → FastAPI 추론 → `class_id`와 Furniture 연결 시도 → DB 저장 → 201 응답까지 완성한다. 탐지별 Furniture 또는 bbox가 없어도 그 탐지와 나머지 결과를 저장·응답한다. 이미지는 한 저장 폴더에 두고 이동하지 않는다. 성공 이미지는 24시간, 완전히 저장된 실패 이미지와 실패 로그는 7일 동안 보관한다.

```text
React ── multipart ──▶ VisionController
                          │
                          ▼
                     VisionService
                     ├─ 요청 전체 검증
                     ├─ ImageStorageService: 파일 저장
                     ├─ YoloClient: FastAPI 추론
                     ├─ VisionPersistenceService: 성공 결과 DB 트랜잭션
                     └─ VisionLogService: 실패 원인 독립 트랜잭션
                                               │
                                               ▼
                              VisionImage + VisionDetection / VisionLog
```

Spring의 `@RestController`는 HTTP 경계, `@Service`는 처리 흐름, `JpaRepository`는 DB 접근을 맡는다. 생성자 주입을 쓰면 각 객체의 필요한 의존성이 드러나고 테스트에서 가짜 의존성으로 바꾸기도 쉽다. 파일 저장과 FastAPI 호출 동안 DB 트랜잭션을 열어 두지 않는다. 성공 결과의 저장 트랜잭션이 롤백되어도 실패 로그는 별도 트랜잭션으로 남긴다.

이 문서의 Java 코드는 **일반 클래스와 Lombok**을 사용한다. `record`를 새로 만들지 않는다. 기존 `ApiResponse`/`ErrorResponse`의 `record`는 이번 Vision 기능의 필수 변경 사항이 아니므로 이 단계에서 사용 방식만 유지한다.

### 시작 전 확인

- `spring-backend`는 Java 21, Spring Boot 4.1.2, Gradle 프로젝트다. 이 프로젝트에서 검증 명령은 `spring-backend` 디렉터리의 `.\gradlew.bat`이다.
- 14번의 `YoloClient.inference(MultipartFile)`가 `/inferences`를 호출하고 `InferenceResponse.detections`를 받는다.
- `FurnitureRepository`의 `findByYoloId(Integer)`와 `findByNameEn(String)`가 있는지 확인한다.
- 11번에서 만든 `VisionImage`, `VisionDetection`, `VisionLog`, `Estimate` Entity의 만료 시각과 관계를 확인한다. 이 단계에서는 Vision Entity에 필요한 생성자와 상태 변경 메서드를 추가한다.
- 이 문서의 Controller까지 모든 파일을 작성한 후 첫 컴파일을 실행한다. 중간에는 참조하는 클래스가 아직 없어 컴파일이 실패할 수 있다.

## 2. HTTP 계약을 먼저 고정한다

`frontend/src/services/visionApi.js`는 `rooms` JSON 문자열 하나와 같은 이름의 `files` 파트를 반복해서 보낸다. `file_index`는 파일 배열에서 0부터 시작하는 위치다. 방의 처리·응답 순서는 `rooms` 배열의 순서를 따른다. 견적 요청의 `sort_order`는 견적 단계에서 별도로 정한다.

```text
POST /api/vision/
Content-Type: multipart/form-data
rooms=[{"room_type":"LIVING","file_index":0}]
files=<living.jpg>
```

Spring의 비즈니스 성공 응답은 9번에서 만든 `ApiResponse`로 감싼다. **FastAPI 응답은 감싸지 않는다.** Spring의 결과 객체가 `data.results` 안에 들어가고, 기존 화면이 읽는 필드명은 `snake_case`다.

```json
{
  "success": true,
  "data": {
    "results": [
      {
        "vision_image_id": 1,
        "room_type": "LIVING",
        "image_url": "http://localhost:8080/media/vision/uuid.jpg",
        "detections": [
          {
            "detection_id": 10,
            "yolo_id": 4,
            "yolo_class": "sofa_lg",
            "furniture_id": 20,
            "name_kr": "소파(대형)",
            "name_en": "sofa_lg",
            "category": "GENERAL_FURNITURE",
            "confidence": 0.77907,
            "bbox": {"x": 0.28, "y": 0.76, "w": 0.42, "h": 0.29},
            "description": "2인 이상 소파 기준",
            "reference_model": null,
            "reference_url": null,
            "guide_size_cm": {"width_cm": 190, "depth_cm": 95, "height_cm": 83},
            "needs_disassembly": false
          }
        ]
      }
    ]
  }
}
```

기존 React는 `response.data.results`를 직접 사용한다. Spring 연결 시에는 `frontend/src/services/visionApi.js`에서 Axios 응답의 `response.data.data`를 반환하도록 바꿔야 한다. 이 변경은 12번의 화면 연결 확인에서 한다. `image_url`은 브라우저에서 열 수 있는 주소여야 한다.

YOLO가 탐지했지만 해당 `class_id`의 Furniture 정책 행이 없을 때도 성공 응답의 `detections`에 포함한다. 예를 들어 위 목록에 다음 탐지를 추가할 수 있다. 이는 추론 실패가 아니며 `VisionLog`에 실패 이력을 남기지 않는다.

```json
{
  "detection_id": 11,
  "yolo_id": 17,
  "yolo_class": "unknown_object",
  "furniture_id": null,
  "name_kr": null,
  "name_en": null,
  "category": null,
  "confidence": 0.82411,
  "bbox": {"x": 0.35, "y": 0.46, "w": 0.20, "h": 0.31},
  "description": null,
  "reference_model": null,
  "reference_url": null,
  "guide_size_cm": null,
  "needs_disassembly": false
}
```

`furniture_id: null`은 가구 정책과 연결되지 않았다는 뜻이다. YOLO 원본 `class_id`·`class_name`은 DB와 응답의 `yolo_id`·`yolo_class`에 보존한다. bbox가 없는 탐지 한 건은 `bbox: null`로 응답하고, 탐지가 전혀 없는 방만 `detections: []`로 응답한다. 표시 이름, 박스 표시, 견적 선택 방식은 프론트 연결 단계에서 결정한다.

현재 `yolo/app/schemas.py`의 `Detection.bbox`는 필수이고 `yolo_service.py`도 모든 실제 탐지에 bbox를 만든다. 따라서 정상 FastAPI 응답에서는 bbox 누락이 예상되지 않는다. 추후 FastAPI 자체가 bbox 없는 탐지를 반환해야 한다면 그 스키마도 `bbox: BoundingBox | None = None`으로 바꿔야 한다. 아래 Spring 저장 코드는 bbox가 `null`인 탐지 한 건을 받더라도 요청 전체를 실패시키지 않도록 작성한다.

## 3. 파일 작성 순서를 확인한다

아래 경로는 모두 `spring-backend/src/main/java/com/zimpic/backend/` 아래다. 표의 순서대로 파일을 작성한다. 코드 블록에 `package`와 클래스 선언이 있으면 별도 `.java` 파일로 만들고, 메서드만 제시된 코드는 표에 지정한 클래스 내부에 추가한다.

| 순서 | 파일 | 완료 시 확인할 것 |
| --- | --- | --- |
| 1 | `dto/request/RoomUploadRequest.java` | multipart `rooms` 원소를 Jackson으로 파싱 |
| 2 | `service/ImageStorageService.java` | 파일 저장과 불완전한 파일 삭제, `StoredImage` 일반 클래스 |
| 3 | `config/VisionWebConfig.java` | `/media/vision/**` 공개 경로 |
| 4 | `service/ImageFileValidator.java` | 저장 전 실제 이미지 형식·해석 가능 여부·픽셀 크기 확인 |
| 5 | 11번에서 만든 `entity/VisionImage.java`, `VisionDetection.java` | 유효한 Entity 생성자 |
| 6 | `repository/VisionImageRepository.java`, `VisionDetectionRepository.java` | JPA 저장 기능 |
| 7 | `dto/response/vision/`의 응답 클래스 5개 | React가 사용하는 `snake_case` 계약 |
| 8 | `repository/VisionLogRepository.java`, `service/VisionLogService.java` | 실패 이력을 별도 트랜잭션에 저장 |
| 9 | `service/VisionPreparedRoom.java` | DB 저장 전 중간 데이터 |
| 10 | `service/VisionPersistenceService.java` | 성공 Entity 저장과 DTO 변환 |
| 11 | `service/VisionService.java` | 요청 검증부터 실패 로그 기록까지 전체 흐름 |
| 12 | `controller/VisionController.java` | multipart 요청과 201 응답 |

요청 DTO는 `dto.request`, Service는 `service` 패키지에 만든다. 응답 DTO는 `dto.response.vision` 하위 패키지에 둔다.

## 4. 설정과 요청 오류를 준비한다

`src/main/resources/application.properties`에 아래 설정을 추가한다. `vision.public-path` 끝의 `/`는 파일명 결합에 필요하다.

```properties
vision.storage-root=${VISION_STORAGE_ROOT:uploads/vision}
vision.public-path=/media/vision/
vision.max-file-size=10485760
vision.max-image-width=4096
vision.max-image-height=4096
vision.success-retention=24h
vision.failure-retention=7d
spring.servlet.multipart.max-file-size=10MB
spring.servlet.multipart.max-request-size=60MB
```

`vision.max-file-size`는 개별 파일의 애플리케이션 검증 한도다. `vision.max-image-width`와 `vision.max-image-height`는 압축을 푼 이미지의 가로·세로 픽셀 한도다. `spring.servlet.multipart.*`는 Service에 들어오기 전에 Spring의 multipart 파서가 적용하는 한도다. 요청 전체 한도는 방 여러 개를 허용하기 위해 별도로 둔다. `uploads/`는 실행 중 만들어지는 파일이므로 `.gitignore`에 등록한다.

### 4.1 이미지 업로드 오류 코드를 추가한다

`exception/ErrorCode.java`에 Vision 기능에서 사용할 상수를 추가한다. 이미 있는 항목은 중복하지 않는다. 열거형 상수의 마지막 항목에 붙는 세미콜론(`;`) 앞에 배치한다.

```java
// ErrorCode enum의 상수 목록에 추가
IMAGE_FILE_REQUIRED(HttpStatus.BAD_REQUEST, "이미지 파일을 확인해 주세요."),
IMAGE_FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "이미지 파일은 10MB 이하만 업로드할 수 있습니다."),
UNSUPPORTED_IMAGE_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "JPG, JPEG, PNG, WEBP 이미지만 업로드할 수 있습니다."),
IMAGE_INVALID_CONTENT(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않거나 읽을 수 없는 이미지 파일입니다."),
IMAGE_DIMENSIONS_EXCEEDED(HttpStatus.CONTENT_TOO_LARGE, "이미지의 가로 또는 세로 크기가 제한을 초과했습니다."),
FILE_STORAGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "이미지 파일을 저장하는 중 오류가 발생했습니다."),
```

각각 필수 파일 누락(400), 파일 크기 초과(413), 지원하지 않는 요청 형식(415), 읽을 수 없는 이미지 내용(415), 픽셀 크기 초과(413), 저장 실패(500)를 나타낸다. `HttpStatus`가 import되어 있지 않다면 `org.springframework.http.HttpStatus`를 import한다. 413은 Spring Boot 4의 `HttpStatus.CONTENT_TOO_LARGE`로 지정한다.

### 4.2 multipart 크기 초과 예외를 매핑한다

`GlobalExceptionHandler`에는 Spring multipart 파서가 Service보다 먼저 던지는 `MaxUploadSizeExceededException`을 다음처럼 매핑한다. `org.springframework.web.multipart.MaxUploadSizeExceededException`, `jakarta.servlet.http.HttpServletRequest`, `java.util.UUID`, `com.zimpic.backend.service.VisionLogService`를 import한다. 기존 Handler에 `VisionLogService` 생성자 의존성을 추가하고, 클래스 내부에서 405 처리 메서드 다음, 공통 500 처리 메서드 앞에 아래 메서드를 넣는다. 예외 처리 우선순위는 메서드의 위치가 아니라 `@ExceptionHandler`에 지정한 예외 타입으로 결정된다.

```java
// GlobalExceptionHandler 클래스 내부에 추가한다.
private final VisionLogService visionLogService;

public GlobalExceptionHandler(VisionLogService visionLogService) {
    this.visionLogService = visionLogService;
}

@ExceptionHandler(MaxUploadSizeExceededException.class)
public ResponseEntity<ErrorResponse> handleMaxUploadSize(
    MaxUploadSizeExceededException exception, HttpServletRequest request
) {
    ErrorCode code = ErrorCode.IMAGE_FILE_TOO_LARGE;
    String path = request.getRequestURI();
    if ("/api/vision".equals(path) || path.startsWith("/api/vision/")) {
        try {
            visionLogService.recordFailure(UUID.randomUUID(), null, null,
                "MULTIPART_PARSE", new BusinessException(code, exception), null);
        } catch (RuntimeException logFailure) {
            log.error("Vision multipart 실패 이력 저장 실패", logFailure);
            log.error("Vision multipart 원본 오류", exception);
        }
    }
    return ResponseEntity.status(code.httpStatus())
        .body(ErrorResponse.of(code, code.defaultMessage()));
}
```

`@RestControllerAdvice`는 Controller에서 나온 예외를 공통 HTTP 응답으로 바꾼다. Service는 HTTP 응답 객체를 직접 만들지 않고 `BusinessException`을 던진다. multipart 필수 파트 누락처럼 Controller에 진입하기 전 발생하는 다른 Vision 요청 오류도 같은 방식으로 파일 경로 없는 로그를 남기고 원래 HTTP 상태를 유지한다.

## 5. 요청 DTO와 이미지 저장 파일을 작성한다

### 5.1 `dto/request/RoomUploadRequest.java`

`dto/request/RoomUploadRequest.java`를 새로 만든다. Jackson은 기본 생성자로 객체를 만들고 setter로 JSON 값을 넣는다. `@JsonProperty`는 외부의 `snake_case`와 Java의 `camelCase`를 잇는다.

```java
package com.zimpic.backend.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString
@NoArgsConstructor
public class RoomUploadRequest {
    // JSON 필드명은 snake_case, Java 필드명은 camelCase로 둔다.
    @JsonProperty("room_type")
    private String roomType;

    @JsonProperty("file_index")
    private Integer fileIndex;

}
```

### 5.2 `service/ImageStorageService.java`

원본 파일명을 실제 저장 경로에 사용하지 않는다. UUID와 서버가 허용한 확장자로 저장한다. 파일을 쓰는 도중 실패한 불완전한 파일은 삭제하고, 완전히 저장한 뒤 추론 또는 DB 단계에서 실패한 이미지는 같은 폴더에 둔다. `StoredImage`는 일반 클래스와 Lombok으로 작성한다.

`storageRoot`는 Java나 Spring의 유틸리티 이름이 아니라 **이 클래스에 선언하는 `Path` 타입 필드**다. Spring이 `application.properties`의 `vision.storage-root` 값을 생성자에 전달하고, 생성자에서 `this.storageRoot`에 저장한다. `Path`는 Java 표준 라이브러리(`java.nio.file.Path`)의 경로 타입이다.

```java
package com.zimpic.backend.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ImageStorageService {
    private final Path storageRoot;
    private final String publicPath;

    public ImageStorageService(
        @Value("${vision.storage-root}") Path storageRoot,
        @Value("${vision.public-path}") String publicPath
    ) {
        this.storageRoot = storageRoot.toAbsolutePath().normalize();
        this.publicPath = publicPath;
    }

    public StoredImage store(MultipartFile file, String extension) {
        // 원본 파일명 대신 UUID로 저장할 파일 이름과 경로를 만든다.
        String storedName = UUID.randomUUID() + extension;
        Path target = storageRoot.resolve(storedName).normalize();
        // 저장 경로가 지정한 폴더 바깥을 가리키면 거부한다.
        if (!target.startsWith(storageRoot)) {
            throw new BusinessException(ErrorCode.FILE_STORAGE_FAILED);
        }

        // 이번 요청이 파일을 만들었을 때만 실패 후 삭제한다.
        boolean targetCreated = false;
        try {
            // 저장 폴더가 없으면 만들고, 새 파일의 쓰기 스트림을 연다.
            Files.createDirectories(storageRoot);
            // CREATE_NEW는 같은 이름이 있으면 실패하며 기존 파일은 건드리지 않는다.
            OutputStream output = Files.newOutputStream(target,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            targetCreated = true;
            try {
                // 업로드 파일을 읽어 새 파일에 기록한다.
                InputStream input = file.getInputStream();
                try {
                    input.transferTo(output);
                } finally {
                    // 복사 성공·실패와 관계없이 입력 스트림을 닫는다.
                    input.close();
                }
            } finally {
                // 출력 스트림도 반드시 닫는다.
                output.close();
            }
            // 이후 DB 저장과 HTTP 응답에 쓸 경로 정보를 반환한다.
            String original = file.getOriginalFilename();
            return new StoredImage(target, publicPath + storedName,
                original == null ? "" : original);
        } catch (IOException exception) {
            // 부분 저장된 파일만 지운다. UUID가 충돌한 기존 파일은 지우지 않는다.
            if (targetCreated) {
                deleteQuietly(target);
            }
            throw new BusinessException(ErrorCode.FILE_STORAGE_FAILED, exception);
        }
    }

    public void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            log.warn("Vision 파일 정리 실패: {}", path, exception);
        }
    }

    @Getter
    @AllArgsConstructor
    public static class StoredImage {
        private final Path path;
        private final String publicPath;
        private final String originalFilename;
    }
}
```

`storageRoot.resolve(storedName)`은 저장 디렉터리 뒤에 생성한 파일명을 붙인다. 예를 들어 `storageRoot`가 `C:\app\uploads\vision`이고 `storedName`이 `abc.jpg`면 결과는 `C:\app\uploads\vision\abc.jpg`다. 이어지는 `normalize()`는 경로의 `.`과 `..` 부분을 정리한다. `target`은 최종 저장 파일의 `Path`이고, `target.startsWith(storageRoot)`는 계산된 경로가 저장 디렉터리 아래에 있는지 검사한다. `resolve()`와 `normalize()`는 모두 `Path`가 제공하는 메서드다.

`Files.createDirectories(storageRoot)`는 저장 폴더와 필요한 상위 폴더를 만든다. 폴더가 이미 있으면 그대로 진행한다. 이어지는 파일 열기 코드는 다음처럼 읽는다.

- `OutputStream output`: 파일에 바이트를 쓸 때 사용하는 통로를 담는 변수다.
- `Files.newOutputStream(...)`: 지정한 파일을 쓰기 위해 통로를 연다. 이 호출이 성공하면 `target` 위치에 빈 파일이 생긴다.
- `target`: 앞에서 계산한 실제 저장 파일 경로다.
- `StandardOpenOption.CREATE_NEW`: 파일이 없을 때만 새로 만든다. 같은 이름이 이미 있으면 예외가 발생하고 그 파일은 덮어쓰지 않는다.
- `StandardOpenOption.WRITE`: 열린 파일에 바이트를 쓸 수 있게 한다.

이 시점에는 파일을 열었을 뿐 이미지 내용은 아직 쓰지 않았다. 내용은 뒤의 `input.transferTo(output)`에서 기록한다. `targetCreated`는 **이번 요청이 실제로 새 파일을 만든 경우에만** `true`다. UUID가 충돌하면 파일을 열지 못해 `false`로 남으므로, 오류 처리에서 다른 파일을 삭제하지 않는다.

`InputStream input = file.getInputStream()`은 업로드 파일을 읽는 스트림을 연다. `input.transferTo(output)`은 읽은 내용을 새 파일에 쓴다. 각각의 `finally`에서 입력·출력 스트림을 닫는다. 읽거나 쓰다가 `IOException`이 나면 바깥 `catch`가 이번 요청의 부분 저장 파일을 삭제한다. Java 21에서는 이 일반 `try`/`finally` 문법과 `InputStream.transferTo()`를 사용할 수 있다. 파일 저장이 끝난 다음 추론이나 DB 저장이 실패하면 완성된 파일은 그대로 두고 `VisionLog`에 파일명을 기록한다. 프로세스가 강제로 종료되면 Java의 예외 처리 자체가 실행되지 않으므로 DB에 연결되지 않은 파일을 찾는 정기 작업이 필요하다.

`Path`는 디스크 저장과 정리에 쓰고 `publicPath`는 DB와 HTTP URL에 쓴다. 생성자의 `toAbsolutePath()`는 상대 경로를 **프로그램 실행 위치를 기준으로** 절대 경로로 바꾼다. 따라서 실행 위치를 바꾸면 상대 경로가 가리키는 실제 디렉터리도 달라질 수 있다. `ImageStorageService`와 `VisionWebConfig`는 같은 설정값을 같은 방식으로 변환해야 저장과 조회가 일치한다.

### 5.3 `config/VisionWebConfig.java`

`VisionWebConfig`는 **브라우저가 요청하는 URL과 서버의 실제 파일 경로를 연결하는 설정**이다. 예를 들어 `/media/vision/abc.jpg` 요청을 `uploads/vision/abc.jpg` 파일에 연결한다. `ImageStorageService`가 파일을 저장하더라도 이 연결이 없으면 브라우저의 이미지 URL 요청은 404가 될 수 있다.

`VisionWebConfig`도 **Spring Bean으로 생성된다.** `@Configuration`이 붙은 클래스를 컴포넌트 스캔이 찾아 등록하기 때문이다. 메인 클래스 `SpringBackendApplication`이 `com.zimpic.backend` 패키지에 있으므로, 그 아래의 `com.zimpic.backend.config`도 스캔 대상이다. 따라서 이 클래스 자체를 등록하려고 별도의 `@Bean` 메서드를 만들 필요는 없다. `WebMvcConfigurer`의 `addResourceHandlers()`를 구현하면 아래처럼 URL 경로와 파일 저장 폴더를 연결할 수 있다.

```java
package com.zimpic.backend.config;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class VisionWebConfig implements WebMvcConfigurer {
    private final Path storageRoot;
    private final String publicPath;

    public VisionWebConfig(
        @Value("${vision.storage-root}") Path storageRoot,
        @Value("${vision.public-path}") String publicPath
    ) {
        this.storageRoot = storageRoot.toAbsolutePath().normalize();
        this.publicPath = publicPath;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // /media/vision/ URL을 실제 이미지 저장 폴더에 연결한다.
        registry.addResourceHandler(publicPath + "**")
            .addResourceLocations(storageRoot.toUri().toString());
    }
}
```

예를 들어 `storageRoot`가 `C:\app\uploads\vision`이라면 `GET /media/vision/abc.jpg` 요청에 `C:\app\uploads\vision\abc.jpg` 파일을 반환한다. `addResourceHandler(publicPath + "**")`는 `vision.public-path`에서 브라우저가 요청하는 URL 범위를 만들고, `addResourceLocations(storageRoot.toUri().toString())`는 실제 파일을 찾을 디스크 위치다. `toUri()`는 Windows 경로를 Spring이 사용할 수 있는 `file:` URI로 바꾼다.

`ImageStorageService`와 `VisionWebConfig`의 `vision.storage-root`가 같아야 반환한 URL이 실제 저장 파일을 가리킨다. 이 폴더의 파일은 UUID URL을 아는 사람이 접근할 수 있다. 실패 응답에는 URL을 보내지 않지만, URL 자체가 접근 제한을 제공하지는 않는다. 운영 배포에서는 프록시의 주소와 외부 저장소 적용 여부를 별도로 확인한다.

### 5.4 `service/ImageFileValidator.java` — 저장 전 이미지 내용 확인

파일명 확장자와 `MultipartFile.getContentType()`은 클라이언트가 지정할 수 있다. 따라서 `room.jpg` 또는 `image/jpeg`라는 표시만으로 JPEG라고 판단하지 않는다. 파일을 디스크에 저장하거나 FastAPI에 보내기 전에 **용량 → 실제 형식 → 픽셀 크기 → 이미지 디코딩** 순서로 검사한다. 허용 형식은 JPEG·PNG·WEBP이고 GIF는 이름을 `.jpg`로 바꾸어도 거부한다. 저장 확장자는 원본 이름이 아니라 확인된 형식에서 정한다. 이 검사는 업로드 파일을 이미지로 해석할 수 있는지 확인하는 단계이며 악성코드 탐지를 보장하지는 않는다. [OWASP 파일 업로드 지침](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)도 요청의 Content-Type을 신뢰하지 말고 여러 검사를 조합하도록 안내한다.

Java 기본 `ImageIO`만으로는 WEBP 읽기를 보장할 수 없다. [TwelveMonkeys의 WEBP ImageIO 플러그인](https://github.com/haraldk/TwelveMonkeys)을 사용한다. `spring-backend/build.gradle`의 `dependencies`에 다음 항목을 추가한다. 배포 전에는 사용 중인 플러그인 버전의 보안 수정 사항을 확인한다.

```gradle
implementation 'com.twelvemonkeys.imageio:imageio-webp:3.15.3'
```

서버를 시작할 때 허용 형식인 JPEG·PNG·WEBP의 Reader가 등록됐는지 먼저 확인한다. 하나라도 없으면 서버 설정 문제이므로 시작을 실패시키고, 사용자 업로드 오류로 처리하지 않는다. 이후 개별 요청에서 `getImageReaders(imageInput)`이 데이터의 앞부분을 보고 처리 가능한 Reader 후보를 찾는다. `setInput()`은 선택한 Reader에 입력 스트림을 연결하고, `getFormatName()`은 **선택된 Reader의 형식 이름**을 돌려준다. 파일 안에 저장된 확장자 문자열을 꺼내는 메서드는 아니다. 후보가 비어 있다는 사실만으로 파일이 이미지가 아니라고 단정하지 않는다. 헤더만 보고 끝내지 않고 가로·세로 한도를 확인한 뒤 첫 이미지를 실제로 디코딩한다. 한도 검사를 먼저 하므로 매우 큰 이미지를 무조건 메모리에 펼치지 않는다. `MemoryCacheImageInputStream`을 사용하므로 이 검사 과정에서 ImageIO의 임시 디스크 캐시를 만들지 않는다. `finally`에서 Reader와 입력 스트림을 명시적으로 정리한다.

```java
package com.zimpic.backend.service;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ImageFileValidator {
    // 허용하는 요청 MIME 타입과 저장 확장자를 한곳에 모은다.
    private static final Map<String, String> IMAGE_EXTENSIONS = Map.of(
        MediaType.IMAGE_JPEG_VALUE, ".jpg",
        MediaType.IMAGE_PNG_VALUE, ".png",
        "image/webp", ".webp"
    );

    private final long maxFileSize;
    private final int maxWidth;
    private final int maxHeight;

    public ImageFileValidator(
        @Value("${vision.max-file-size}") long maxFileSize,
        @Value("${vision.max-image-width}") int maxWidth,
        @Value("${vision.max-image-height}") int maxHeight
    ) {
        this.maxFileSize = maxFileSize;
        this.maxWidth = maxWidth;
        this.maxHeight = maxHeight;
        requireReader("jpeg");
        requireReader("png");
        requireReader("webp");
    }

    private void requireReader(String format) {
        // 서버에 디코더가 빠진 상태를 개별 사용자의 파일 오류로 오인하지 않는다.
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) {
            throw new IllegalStateException(format + " 이미지 Reader가 등록되지 않았습니다.");
        }
        readers.next().dispose();
    }

    public String validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.IMAGE_FILE_REQUIRED);
        }
        if (file.getSize() > maxFileSize) {
            throw new BusinessException(ErrorCode.IMAGE_FILE_TOO_LARGE);
        }

        // 클라이언트가 보낸 Content-Type을 허용 형식의 확장자로 바꾼다.
        // 이 값만 믿지 않고 아래에서 파일 내용을 읽어 실제 형식과 비교한다.
        String declaredExtension = IMAGE_EXTENSIONS.get(file.getContentType());
        if (declaredExtension == null) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_IMAGE_TYPE);
        }
        return inspectImageContent(file, declaredExtension);
    }

    private String inspectImageContent(MultipartFile file, String declaredExtension) {
        InputStream input = null;
        ImageInputStream imageInput = null;
        ImageReader reader = null;
        try {
            input = file.getInputStream();
            imageInput = new MemoryCacheImageInputStream(input);
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                // Reader는 시작할 때 확인했다. 이 입력과 맞는 Reader를 찾지 못한 경우다.
                throw new BusinessException(ErrorCode.IMAGE_INVALID_CONTENT);
            }

            reader = readers.next();
            // 이 Reader가 검사할 입력 스트림을 연결한다. 아직 이미지 전체를 읽지는 않는다.
            reader.setInput(imageInput, true, true);
            // 입력을 읽을 수 있다고 판단한 Reader의 형식 이름을 확인한다.
            String formatName = reader.getFormatName().toLowerCase(Locale.ROOT);
            String actualExtension;
            switch (formatName) {
                case "jpeg":
                case "jpg":
                    actualExtension = ".jpg";
                    break;
                case "png":
                    actualExtension = ".png";
                    break;
                case "webp":
                    actualExtension = ".webp";
                    break;
                default:
                    throw new BusinessException(ErrorCode.UNSUPPORTED_IMAGE_TYPE);
            }
            if (!actualExtension.equals(declaredExtension)) {
                throw new BusinessException(ErrorCode.IMAGE_INVALID_CONTENT);
            }

            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width < 1 || height < 1) {
                throw new BusinessException(ErrorCode.IMAGE_INVALID_CONTENT);
            }
            if (width > maxWidth || height > maxHeight) {
                throw new BusinessException(ErrorCode.IMAGE_DIMENSIONS_EXCEEDED);
            }
            BufferedImage decoded = reader.read(0);
            if (decoded == null) {
                throw new BusinessException(ErrorCode.IMAGE_INVALID_CONTENT);
            }
            return actualExtension;
        } catch (IOException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.IMAGE_INVALID_CONTENT, exception);
        } finally {
            if (reader != null) {
                reader.dispose();
            }
            if (imageInput != null) {
                try {
                    imageInput.close();
                } catch (IOException closeException) {
                    log.warn("이미지 검사 스트림 정리 실패", closeException);
                }
            }
            if (input != null) {
                try {
                    input.close();
                } catch (IOException closeException) {
                    log.warn("업로드 입력 스트림 정리 실패", closeException);
                }
            }
        }
    }
}
```

이 검증은 **파일 저장 전**에 수행한다. Reader 등록 확인은 서버 설정 오류를 구분하는 첫 단계이고, 정상 샘플 디코딩 테스트는 플러그인이 실제로 작동하는지 확인하는 두 번째 단계다. 개별 파일에서 Reader가 없거나 디코딩이 실패하면 지원하지 않거나 읽을 수 없는 입력으로 응답하지만, 그 파일의 정확한 실패 원인을 `hasNext()`만으로 단정하지 않는다. 형식·크기 검사와 디코딩을 통과한 파일도 이미지 처리 라이브러리의 취약점이나 파일 안의 모든 악성 내용을 완전히 배제하는 것은 아니다. 공개 URL 제공 방식, 응답의 Content-Type과 `X-Content-Type-Options: nosniff`, 이미지 처리 라이브러리 업데이트는 [배포 전·후 추가 고려사항](../03-production-checklist.md)에서 함께 점검한다.

허용 형식 목록도 `application.properties`로 옮길 수는 있다. 다만 설정에 새 MIME만 추가해도 ImageIO Reader, 위의 실제 형식별 확장자 결정, FastAPI 디코더와 프론트 업로드 계약이 자동으로 지원되는 것은 아니다. 현재 세 형식은 코드의 `IMAGE_EXTENSIONS`에 모으고, 새 형식을 지원할 때 해당 구성과 테스트를 함께 추가한다. 파일 용량·가로·세로처럼 운영 환경마다 조정할 값은 설정 파일에 둔다.

## 6. JPA 저장에 필요한 생성자와 Repository를 만든다

`VisionImage`는 **업로드한 방 이미지 한 장의 DB 정보**다. 이미지 파일 자체는 디스크에 저장하고, 이 Entity에는 방 종류, 파일을 찾을 경로와 원본 파일명을 기록한다. 이미지를 전송하는 역할은 Controller와 `MultipartFile`이 맡는다. `VisionDetection`은 **그 이미지에서 찾은 가구 한 건의 추론 결과**다. YOLO 분류값, 매핑된 경우의 Furniture 정책, 신뢰도, 이미지 안의 위치(bbox)를 기록한다. 이미지 한 장에서 가구가 여러 개 발견될 수 있으므로 `VisionImage` 한 건에 `VisionDetection` 여러 건이 연결된다.

`@NoArgsConstructor(PROTECTED)`는 JPA가 Entity를 읽을 때 필요하다. Service가 새 Entity를 만들 때에는 아래 생성자로 필수 값을 한 번에 전달한다. 전체 필드 Setter를 추가하지 않는다.

11번에서 작성한 `entity/VisionImage.java` **클래스 내부**에 다음 생성자를 추가한다.

```java
public VisionImage(String roomType, String image, String imageFileName,
                   Instant expiresAt) {
    // 한 방의 원본 이미지 정보를 저장한다.
    this.roomType = roomType;
    this.image = image; // 로컬 절대 경로가 아닌 /media/vision/... 경로
    this.imageFileName = imageFileName;
    this.expiresAt = expiresAt;
}

public void extendExpiry(Instant candidate) {
    if (candidate.isAfter(this.expiresAt)) {
        this.expiresAt = candidate;
    }
}
```

`Instant`는 `java.time.Instant`를 사용한다. 성공 이미지의 최초 만료 시각은 업로드 성공 시각부터 24시간 뒤다. 견적 생성 Service가 `extendExpiry()`로 견적 만료 시각까지 연장한다.

기존 PostgreSQL에 `vision_image.sort_order` 컬럼이 남아 있다면 다음 스키마 변경으로 삭제한다. Spring Entity에서 필드를 제거해도 기존 DB 컬럼은 자동으로 없어지지 않는다. 견적 방의 `sort_order`는 별도 컬럼이므로 삭제하지 않는다.

```sql
ALTER TABLE vision_image DROP COLUMN IF EXISTS sort_order;
```

11번에서 작성한 `entity/VisionDetection.java` **클래스 내부**에 다음 생성자를 추가한다. `BigDecimal`은 필요하면 `java.math.BigDecimal`을 import한다.

```java
public VisionDetection(VisionImage visionImage, Integer yoloId,
                       String yoloClass, Furniture furniture,
                       BigDecimal confidence, BigDecimal bboxX,
                       BigDecimal bboxY, BigDecimal bboxW, BigDecimal bboxH) {
    // 탐지 결과를 이미지와 연결하고, 매핑된 경우 가구 정책도 연결한다.
    this.visionImage = visionImage;
    this.yoloId = yoloId;
    this.yoloClass = yoloClass;
    this.furniture = furniture;
    this.confidence = confidence;
    this.bboxX = bboxX;
    this.bboxY = bboxY;
    this.bboxW = bboxW;
    this.bboxH = bboxH;
}
```

YOLO 탐지에는 confidence가 있고 bbox는 없을 수도 있다. 자동 추가 실외기는 추론된 객체가 아니므로 두 값이 모두 `null`이다. `Furniture` 관계는 매핑된 탐지의 가구 정책 이름·크기를 조회하는 데 사용한다. 매핑되지 않은 탐지는 `furniture = null`로 저장한다. 4-1에서 만든 Entity의 `furniture_id`와 bbox 컬럼은 이미 `null`을 허용한다.

다음 두 Repository는 **각각 별도 파일**이다. `JpaRepository`가 `save()`와 `findById()`의 구현을 제공하므로 메서드를 직접 작성하지 않는다.

```java
// repository/VisionImageRepository.java
package com.zimpic.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import com.zimpic.backend.entity.VisionImage;

public interface VisionImageRepository extends JpaRepository<VisionImage, Long> {
    // JpaRepository가 기본 저장·조회 메서드를 제공한다.
}
```

```java
// repository/VisionDetectionRepository.java
package com.zimpic.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import com.zimpic.backend.entity.VisionDetection;

public interface VisionDetectionRepository extends JpaRepository<VisionDetection, Long> {
    // 탐지 결과 저장·조회에는 우선 기본 메서드만 사용한다.
}
```

`FurnitureRepository`에는 11번에서 만든 `findByYoloId(Integer)`와 `findByNameEn(String)`을 사용한다. Spring Data JPA가 메서드 이름을 분석해 조회 쿼리를 만든다.

### 6.1 실패 로그 Entity 생성자

11번에서 작성한 `entity/VisionLog.java` **클래스 내부**에 다음 생성자를 추가한다. 로그 행은 실패할 때만 생성하고 7일 만료 시각을 전달한다.

```java
public VisionLog(UUID requestId, String roomType, Integer fileIndex,
                 String failureStage, String errorCode, String exceptionType,
                 String errorMessage, String retainedFilePath, Instant expiresAt) {
    this.requestId = requestId;
    this.roomType = roomType;
    this.fileIndex = fileIndex;
    this.failureStage = failureStage;
    this.errorCode = errorCode;
    this.exceptionType = exceptionType;
    this.errorMessage = errorMessage;
    this.retainedFilePath = retainedFilePath;
    this.expiresAt = expiresAt;
}
```

## 7. 응답 DTO 다섯 파일을 작성한다

다음 클래스는 모두 `dto/response/vision/` 아래에 **한 클래스당 한 파일**로 둔다. 내부 필드는 `camelCase`로 두고 외부 JSON의 다른 이름만 `@JsonProperty`로 지정한다. `@Getter`는 Jackson이 읽을 접근자를, `@AllArgsConstructor`는 Service가 DTO를 만들 생성자를 제공한다.

`VisionDetection` Entity는 매핑된 경우 `Furniture`와 관계로 연결된다. `FurnitureResponse.entityToDto()`와 같은 패턴으로 `VisionDetectionResponse.entityToDto()`가 저장된 Entity에서 화면에 필요한 값만 꺼낸다. 매핑되지 않은 탐지는 Furniture 유래 필드를 `null`로 두고 YOLO 원본 식별값을 전달한다. bbox가 없는 탐지는 bbox만 `null`로 둔다. 이 변환은 DB 저장 트랜잭션 안에서 호출하므로 지연 로딩된 Furniture 관계도 읽을 수 있다.

```java
// VisionBoundingBoxResponse.java
package com.zimpic.backend.dto.response.vision;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class VisionBoundingBoxResponse {
    // FastAPI의 width/height를 프론트가 쓰는 w/h로 내려준다.
    private final double x;
    private final double y;
    @JsonProperty("w") private final double width;
    @JsonProperty("h") private final double height;
}
```

```java
// VisionGuideSizeResponse.java
package com.zimpic.backend.dto.response.vision;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class VisionGuideSizeResponse {
    // 가구 기준 크기의 단위는 cm다.
    @JsonProperty("width_cm") private final Integer widthCm;
    @JsonProperty("depth_cm") private final Integer depthCm;
    @JsonProperty("height_cm") private final Integer heightCm;
}
```

```java
// VisionDetectionResponse.java
package com.zimpic.backend.dto.response.vision;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.zimpic.backend.entity.Furniture;
import com.zimpic.backend.entity.VisionDetection;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class VisionDetectionResponse {
    // 탐지 한 건의 DB 식별자, 가구 정책, 위치 정보를 담는다.
    @JsonProperty("detection_id") private final Long detectionId;
    @JsonProperty("yolo_id") private final Integer yoloId;
    @JsonProperty("yolo_class") private final String yoloClass;
    @JsonProperty("furniture_id") private final Long furnitureId;
    @JsonProperty("name_kr") private final String nameKr;
    @JsonProperty("name_en") private final String nameEn;
    private final String category;
    private final BigDecimal confidence;
    private final VisionBoundingBoxResponse bbox;
    private final String description;
    @JsonProperty("reference_model") private final String referenceModel;
    @JsonProperty("reference_url") private final String referenceUrl;
    @JsonProperty("guide_size_cm") private final VisionGuideSizeResponse guideSizeCm;
    @JsonProperty("needs_disassembly") private final boolean needsDisassembly;

    public static VisionDetectionResponse entityToDto(VisionDetection detection) {
        Furniture furniture = detection.getFurniture();
        VisionBoundingBoxResponse bbox = detection.getBboxX() == null ? null
            : new VisionBoundingBoxResponse(
                detection.getBboxX().doubleValue(), detection.getBboxY().doubleValue(),
                detection.getBboxW().doubleValue(), detection.getBboxH().doubleValue()
            );
        if (furniture == null) {
            return new VisionDetectionResponse(
                detection.getId(), detection.getYoloId(), detection.getYoloClass(),
                null, null, null, null,
                detection.getConfidence(), bbox, null, null, null, null, false
            );
        }

        VisionGuideSizeResponse guideSize = new VisionGuideSizeResponse(
            furniture.getWidthCm(), furniture.getDepthCm(), furniture.getHeightCm()
        );
        return new VisionDetectionResponse(
            detection.getId(), detection.getYoloId(), detection.getYoloClass(),
            furniture.getId(), furniture.getNameKr(), furniture.getNameEn(),
            furniture.getCategory().name(), detection.getConfidence(), bbox,
            furniture.getDescription(), furniture.getReferenceModel(),
            furniture.getReferenceUrl(), guideSize, furniture.isNeedsDisassembly()
        );
    }
}
```

```java
// VisionRoomResponse.java
package com.zimpic.backend.dto.response.vision;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class VisionRoomResponse {
    // 방 한 개에 속한 이미지 URL과 탐지 목록이다.
    @JsonProperty("vision_image_id") private final Long visionImageId;
    @JsonProperty("room_type") private final String roomType;
    @JsonProperty("image_url") private final String imageUrl;
    private final List<VisionDetectionResponse> detections;
}
```

```java
// VisionUploadResponse.java
package com.zimpic.backend.dto.response.vision;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class VisionUploadResponse {
    // 업로드한 여러 방의 결과를 순서대로 담는다.
    private final List<VisionRoomResponse> results;
}
```

실외기는 탐지 bbox와 confidence가 없으므로 해당 JSON 값이 `null`로 나간다. `boolean needsDisassembly`는 매핑된 Furniture 정책의 기본값을 전달하고, 매핑되지 않은 탐지는 `false`로 둔다. 실제 탐지의 `yolo_id`·`yolo_class`는 가구 정책과 무관하게 YOLO가 반환한 값을 보존한다. 자동 추가 실외기의 `yolo_id`는 `null`이다.

## 8. DB 저장용 Service를 만든다

### 실패 이력 저장 — `repository/VisionLogRepository.java`, `service/VisionLogService.java`

실패가 일어난 작업의 DB 트랜잭션은 롤백될 수 있다. 실패 이력은 별도 Bean의 `REQUIRES_NEW` 트랜잭션에서 저장한다. `VisionService` 자체에는 `@Transactional`을 붙이지 않는다. DB 연결 자체가 끊긴 경우에는 `VisionLog`도 쓸 수 없으므로 같은 `requestId`로 애플리케이션 오류 로그를 남긴다.

```java
package com.zimpic.backend.repository;

import com.zimpic.backend.entity.VisionLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VisionLogRepository extends JpaRepository<VisionLog, Long> {
}
```

```java
package com.zimpic.backend.service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.zimpic.backend.entity.VisionLog;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import com.zimpic.backend.repository.VisionLogRepository;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class VisionLogService {
    private final VisionLogRepository repository;
    private final Duration failureRetention;

    public VisionLogService(VisionLogRepository repository,
        @Value("${vision.failure-retention}") Duration failureRetention) {
        this.repository = repository;
        this.failureRetention = failureRetention;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID requestId, String roomType, Integer fileIndex,
        String stage, RuntimeException exception, String retainedFilePath) {
        ErrorCode code = exception instanceof BusinessException business
            ? business.errorCode() : ErrorCode.INTERNAL_SERVER_ERROR;
        // 애플리케이션이 작성한 검증 문구만 사용한다. 외부 응답이나 요청 원문은 넣지 않는다.
        String message = exception instanceof BusinessException business
            ? business.getMessage() : code.defaultMessage();
        if (message == null) message = code.defaultMessage();
        message = message.replaceAll("[\\r\\n\\t]", " ");
        if (message.length() > 500) message = message.substring(0, 500);
        repository.save(new VisionLog(requestId, roomType, fileIndex, stage,
            code.name(), exception.getClass().getSimpleName(), message,
            retainedFilePath, Instant.now().plus(failureRetention)));
        log.error("Vision 처리 실패: requestId={}, stage={}, fileIndex={}, code={}",
            requestId, stage, fileIndex, code.name(), exception);
    }
}
```

`requestId`는 한 HTTP 요청에 한 번 생성한다. 이미지가 없는 검증 실패는 `roomType`, `fileIndex`, `retainedFilePath`가 `null`인 한 행으로 남긴다. 저장된 이미지가 여러 장이고 요청이 실패하면 같은 `requestId`와 오류로 각 파일의 로그를 남긴다. 실패 이미지의 원본 파일명, 요청 본문, 스택 트레이스는 DB에 쓰지 않는다. 스택 트레이스는 `requestId`가 있는 애플리케이션 로그에서 조회한다.

### 8.1 `service/VisionPreparedRoom.java`

파일과 추론이 끝난 방 한 개의 데이터를 DB 저장 Service에 전달한다. 외부 요청·응답 DTO가 아니므로 `service` 패키지에 둔다.

```java
package com.zimpic.backend.service;

import com.zimpic.backend.client.yolo.dto.InferenceResponse;
import com.zimpic.backend.dto.request.RoomUploadRequest;
import com.zimpic.backend.service.ImageStorageService.StoredImage;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
class VisionPreparedRoom {
    // 파일 저장과 추론을 마친 방 한 개를 DB 저장 단계로 넘긴다.
    private final RoomUploadRequest room;
    private final StoredImage stored;
    private final InferenceResponse inference;
    private final String absoluteImageUrl;
    private final Instant uploadedAt;
}
```

### 8.2 `service/VisionPersistenceService.java`

`@Transactional`은 이 **public 메서드**가 Spring Bean의 프록시를 통해 호출될 때 적용된다. 같은 클래스의 다른 메서드에서 자기 자신의 `@Transactional` 메서드를 호출하면 프록시를 지나지 않으므로, 파일·추론을 조정하는 `VisionService`와 DB 저장용 `VisionPersistenceService`를 분리한다. 이 서비스는 이미 준비된 방 정보를 받아 `VisionImage`·`VisionDetection`을 한 트랜잭션에 저장하고, 저장된 Entity를 `VisionDetectionResponse.entityToDto()`로 응답에 담는다.

```java
package com.zimpic.backend.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.zimpic.backend.client.yolo.dto.BoundingBoxResponse;
import com.zimpic.backend.client.yolo.dto.DetectionResponse;
import com.zimpic.backend.dto.response.vision.VisionDetectionResponse;
import com.zimpic.backend.dto.response.vision.VisionRoomResponse;
import com.zimpic.backend.dto.response.vision.VisionUploadResponse;
import com.zimpic.backend.entity.Furniture;
import com.zimpic.backend.entity.VisionDetection;
import com.zimpic.backend.entity.VisionImage;
import com.zimpic.backend.repository.FurnitureRepository;
import com.zimpic.backend.repository.VisionDetectionRepository;
import com.zimpic.backend.repository.VisionImageRepository;

@Service
public class VisionPersistenceService {
    private final VisionImageRepository imageRepository;
    private final VisionDetectionRepository detectionRepository;
    private final FurnitureRepository furnitureRepository;
    private final Duration successRetention;

    public VisionPersistenceService(VisionImageRepository imageRepository,
        VisionDetectionRepository detectionRepository,
        FurnitureRepository furnitureRepository,
        @Value("${vision.success-retention}") Duration successRetention) {
        this.imageRepository = imageRepository;
        this.detectionRepository = detectionRepository;
        this.furnitureRepository = furnitureRepository;
        this.successRetention = successRetention;
    }

    @Transactional
    public VisionUploadResponse persist(List<VisionPreparedRoom> preparedRooms) {
        // 한 요청의 모든 방과 탐지를 같은 DB 트랜잭션에 저장한다.
        List<VisionRoomResponse> roomResponses = new ArrayList<>();

        for (VisionPreparedRoom prepared : preparedRooms) {
            // 방 이미지를 먼저 저장해야 탐지 결과가 이 이미지를 참조할 수 있다.
            VisionImage image = imageRepository.save(new VisionImage(
                prepared.getRoom().getRoomType(),
                prepared.getStored().getPublicPath(),
                prepared.getStored().getOriginalFilename(),
                prepared.getUploadedAt().plus(successRetention)
            ));

            List<VisionDetectionResponse> detections = new ArrayList<>();
            for (DetectionResponse detection : prepared.getInference().getDetections()) {
                // 매핑되지 않은 Furniture는 null로 두고 탐지 자체는 저장·응답한다.
                Furniture furniture = furnitureRepository
                    .findByYoloId(detection.getClassId()).orElse(null);

                // 탐지 한 건의 DB 정보를 만든다. bbox는 없으면 null로 저장한다.
                BoundingBoxResponse bbox = detection.getBbox();
                VisionDetection visionDetection = new VisionDetection(
                    image,
                    detection.getClassId(),
                    detection.getClassName(),
                    furniture,
                    BigDecimal.valueOf(detection.getConfidence()),
                    bbox == null ? null : BigDecimal.valueOf(bbox.getX()),
                    bbox == null ? null : BigDecimal.valueOf(bbox.getY()),
                    bbox == null ? null : BigDecimal.valueOf(bbox.getWidth()),
                    bbox == null ? null : BigDecimal.valueOf(bbox.getHeight())
                );

                // DB에 저장한 뒤 응답 목록에 추가한다.
                detectionRepository.save(visionDetection);
                VisionDetectionResponse visionDetectionResponse =
                    VisionDetectionResponse.entityToDto(visionDetection);
                detections.add(visionDetectionResponse);

                // 매핑된 에어컨이면 실외기를 바로 뒤에 추가한다.
                String outdoorName = null;
                if (furniture != null) {
                    switch (furniture.getNameEn()) {
                        case "air_conditioner_wall":
                            outdoorName = "ac_outdoor_wall";
                            break;
                        case "air_conditioner_stand":
                            outdoorName = "ac_outdoor_stand";
                            break;
                        default:
                            break;
                    }
                }

                if (outdoorName != null) {
                    // 에어컨에 연결할 실외기 가구 정책을 찾는다.
                    Furniture outdoorFurniture = furnitureRepository.findByNameEn(outdoorName)
                        .orElse(null);
                    if (outdoorFurniture != null) {
                        // 실외기는 추론된 객체가 아니므로 confidence와 bbox가 없다.
                        VisionDetection outdoorDetection = new VisionDetection(
                            image,
                            null,
                            outdoorName,
                            outdoorFurniture,
                            null, null, null, null, null
                        );
                        detectionRepository.save(outdoorDetection);

                        VisionDetectionResponse outdoorResponse =
                            VisionDetectionResponse.entityToDto(outdoorDetection);
                        detections.add(outdoorResponse);
                    }
                }
            }

            // 저장한 방 이미지 정보와 탐지 결과를 방 하나의 응답으로 묶는다.
            VisionRoomResponse visionRoomResponse = new VisionRoomResponse(
                image.getId(), image.getRoomType(),
                prepared.getAbsoluteImageUrl(), detections
            );
            roomResponses.add(visionRoomResponse);
        }
        return new VisionUploadResponse(roomResponses);
    }

}
```

`save()`가 새 Entity를 영속 상태로 만들고, 트랜잭션이 정상 종료되면 변경을 DB에 반영한다. 중간에 `RuntimeException`이 나면 이 메서드 안에서 저장한 DB 변경은 롤백된다. 개별 탐지의 Furniture 매핑 또는 bbox가 없으면 해당 필드만 `null`로 저장·응답하고 나머지 탐지를 계속 처리한다. 이는 요청 전체의 추론 실패가 아니므로 `VisionLog`의 실패 이력이나 실패 이미지 보관 정책을 적용하지 않는다. FastAPI 호출 자체가 실패하거나 응답 전체를 읽을 수 없는 경우의 실패 처리는 9번 흐름을 따른다.

## 9. 전체 흐름 `service/VisionService.java`를 작성한다

`service/VisionService.java`를 새로 만든다. 요청 검증, 파일 저장, FastAPI 추론, DB 저장, 실패 시 파일 보관과 로그 기록을 한 클래스에서 순서대로 조정한다. 아래 코드를 하나의 파일에 작성한다.

```java
package com.zimpic.backend.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.zimpic.backend.client.yolo.YoloClient;
import com.zimpic.backend.client.yolo.dto.InferenceResponse;
import com.zimpic.backend.dto.request.RoomUploadRequest;
import com.zimpic.backend.dto.response.vision.VisionUploadResponse;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import com.zimpic.backend.service.ImageStorageService.StoredImage;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class VisionService {
    private final ObjectMapper objectMapper;
    private final ImageFileValidator imageFileValidator;
    private final ImageStorageService imageStorageService;
    private final YoloClient yoloClient;
    private final VisionPersistenceService persistenceService;
    private final VisionLogService visionLogService;

    public VisionService(
        ObjectMapper objectMapper,
        ImageFileValidator imageFileValidator,
        ImageStorageService imageStorageService,
        YoloClient yoloClient,
        VisionPersistenceService persistenceService,
        VisionLogService visionLogService
    ) {
        this.objectMapper = objectMapper;
        this.imageFileValidator = imageFileValidator;
        this.imageStorageService = imageStorageService;
        this.yoloClient = yoloClient;
        this.persistenceService = persistenceService;
        this.visionLogService = visionLogService;
    }

    /**
     * 한 번의 업로드 요청에 포함된 모든 방을 처리한다.
     * 요청 검증 → 방별 파일 저장과 YOLO 추론 → 전체 결과 DB 저장 순서로 진행하고,
     * 도중에 실패하면 이미 저장된 파일을 추적해 실패 이력을 남긴다.
     */
    public VisionUploadResponse analyze(String roomsJson, List<MultipartFile> files) {
        // 한 요청에서 발생한 여러 실패 로그를 같은 ID로 묶어 찾을 수 있게 한다.
        UUID requestId = UUID.randomUUID();
        // 파일 저장에 성공한 방만 기록한다. 이후 단계가 실패하면 이 Map을 순회해
        // 어떤 파일이 어느 방의 것인지 확인하고, 파일별 실패 로그를 남긴다.
        // LinkedHashMap은 파일을 저장한 순서를 유지한다.
        Map<StoredImage, RoomUploadRequest> storedRooms = new LinkedHashMap<>();
        // 파일 저장과 추론을 모두 마친 방을 모아 마지막에 한 번에 DB에 전달한다.
        List<VisionPreparedRoom> preparedRooms = new ArrayList<>();
        // 현재 처리 중인 방과 단계를 기억해 실패 로그에 원인을 찾을 단서를 남긴다.
        RoomUploadRequest currentRoom = null;
        String stage = "REQUEST_VALIDATION";
        try {
            // rooms는 multipart로 받은 JSON 문자열이므로 Java 방 목록으로 변환한다.
            // 방 개수와 파일 개수, 각 file_index가 유효한지도 먼저 확인한다.
            List<RoomUploadRequest> rooms = parseRooms(roomsJson);
            validateRequest(rooms, files);
            for (RoomUploadRequest room : rooms) {
                currentRoom = room;
                // file_index는 files 목록의 위치다. 해당 방의 파일을 찾아 검사한다.
                MultipartFile file = files.get(room.getFileIndex());
                stage = "IMAGE_VALIDATION";
                // 실제 형식·픽셀 크기·디코딩을 확인한 뒤 확장자를 받는다.
                String extension = imageFileValidator.validate(file);
                stage = "FILE_STORAGE";
                StoredImage stored = imageStorageService.store(file, extension);
                Instant uploadedAt = Instant.now();
                // 추론이나 DB 저장에서 실패해도 방금 저장한 파일을 찾을 수 있게 한다.
                storedRooms.put(stored, room);

                // 저장에 사용한 이미지로 YOLO 추론을 요청한다.
                stage = "INFERENCE";
                InferenceResponse inference = yoloClient.inference(file);
                // 저장 경로(/media/vision/...)를 브라우저가 열 수 있는 절대 URL로 만든다.
                String absoluteUrl = ServletUriComponentsBuilder
                    .fromCurrentContextPath()
                    .path(stored.getPublicPath())
                    .toUriString();
                // DB에는 아직 쓰지 않고, 방·파일·추론 결과를 임시 목록에 모은다.
                preparedRooms.add(new VisionPreparedRoom(
                    room, stored, inference, absoluteUrl, uploadedAt));
            }
            // 모든 방의 추론이 성공한 뒤에만 DB 저장 트랜잭션을 시작한다.
            stage = "DB_SAVE";
            return persistenceService.persist(preparedRooms);
        } catch (RuntimeException exception) {
            // DB 저장이 실패했다면 결과 행은 롤백되지만 파일은 이미 디스크에 있다.
            // 완전히 저장된 이번 요청의 파일을 Map에서 찾아 각각 실패 로그를 남긴다.
            for (Map.Entry<StoredImage, RoomUploadRequest> entry : storedRooms.entrySet()) {
                RoomUploadRequest room = entry.getValue();
                String retainedPath = entry.getKey().getPath()
                    .getFileName().toString();
                recordFailureQuietly(requestId, room.getRoomType(),
                    room.getFileIndex(), stage, exception, retainedPath);
            }
            // 파일 저장 전 실패했거나 현재 방의 파일 저장에 실패했다면,
            // 저장된 파일 경로가 없는 실패 로그도 한 건 남긴다.
            if (storedRooms.isEmpty() || (currentRoom != null
                && !storedRooms.containsValue(currentRoom))) {
                recordFailureQuietly(requestId,
                    currentRoom == null ? null : currentRoom.getRoomType(),
                    currentRoom == null ? null : currentRoom.getFileIndex(),
                    stage, exception, null);
            }
            // 로그 기록 여부와 관계없이 원래 오류를 HTTP 오류 처리기로 전달한다.
            throw exception;
        }
    }

    private void recordFailureQuietly(UUID requestId, String roomType,
        Integer fileIndex, String stage, RuntimeException exception,
        String retainedPath) {
        try {
            visionLogService.recordFailure(requestId, roomType, fileIndex,
                stage, exception, retainedPath);
        } catch (RuntimeException logFailure) {
            // DB 장애로 실패 로그까지 저장하지 못해도 원래 분석 오류를 바꾸지 않는다.
            // 저장 폴더의 미연결 파일은 정기 정리 작업이 파일 시각으로 삭제한다.
            log.error("Vision 실패 이력 저장 실패: requestId={}, stage={}",
                requestId, stage, logFailure);
            log.error("Vision 원본 오류: requestId={}", requestId, exception);
        }
    }

    private List<RoomUploadRequest> parseRooms(String roomsJson) {
        // ObjectMapper가 rooms JSON 배열 문자열을 RoomUploadRequest 목록으로 바꾼다.
        if (roomsJson == null || roomsJson.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "rooms는 필수입니다.");
        }
        try {
            List<RoomUploadRequest> rooms = objectMapper.readValue(
                roomsJson, new TypeReference<List<RoomUploadRequest>>() {}
            );
            if (rooms == null || rooms.isEmpty()) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    "rooms는 한 개 이상이어야 합니다.");
            }
            return rooms;
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                "rooms는 JSON 배열 형식이어야 합니다.");
        }
    }

    private void validateRequest(List<RoomUploadRequest> rooms,
                                 List<MultipartFile> files) {
        // 각 방이 유효한 파일 인덱스 하나를 가리키는지 확인한다.
        if (files == null || files.isEmpty()) {
            throw new BusinessException(ErrorCode.IMAGE_FILE_REQUIRED);
        }
        if (rooms.size() != files.size()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                "rooms와 files의 개수가 일치해야 합니다.");
        }
        // 같은 파일을 두 방이 중복해서 가리키지 않도록 사용한 인덱스를 모은다.
        Set<Integer> usedIndexes = new HashSet<>();
        for (RoomUploadRequest room : rooms) {
            if (room == null || room.getRoomType() == null
                || room.getRoomType().isBlank()) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    "각 room에는 room_type이 필요합니다.");
            }
            Integer index = room.getFileIndex();
            if (index == null || index < 0 || index >= files.size()) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    "file_index가 files 범위를 벗어났습니다.");
            }
            if (!usedIndexes.add(index)) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    "file_index는 중복될 수 없습니다.");
            }
        }
    }

}
```

먼저 모든 방과 파일의 개수·인덱스 대응 관계를 확인하고, 각 파일의 형식·크기는 저장 직전에 한 번 검증한다. 저장 뒤 검증·추론·DB 저장에 실패하면 이번 요청에서 만든 완성 파일을 같은 폴더에 둔다. 같은 `requestId`로 파일마다 실패 로그를 기록하고 원래 예외를 다시 던져 공통 Handler가 HTTP 상태로 바꾸게 한다. 파일 저장 중 생성된 불완전한 파일은 `ImageStorageService`가 삭제하며 로그의 경로는 `null`이다. 파일시스템과 DB는 하나의 트랜잭션으로 묶이지 않으므로, DB 저장 뒤 응답 전 장애 같은 경계 상황은 운영 단계에서 별도 점검한다.

이미지의 용량·MIME·실제 바이트 형식·픽셀 크기·디코딩 검사는 5.4의 `ImageFileValidator`가 맡는다. `VisionService`는 저장 전에 검증기를 호출하고, 검증기가 반환한 확장자를 `ImageStorageService`에 전달한다. 검증 실패 시 아직 파일을 저장하지 않았으므로 파일 경로가 없는 실패 로그를 남긴다.

## 10. `controller/VisionController.java`를 작성한다

`@RequestPart`는 multipart의 특정 이름을 받는다. `rooms`는 브라우저가 넣은 **JSON 문자열 파트**이므로 Service에서 `ObjectMapper`로 파싱한다. `@Parameter`는 Swagger UI에 입력 예시와 `file_index` 설명을 보여주며, 요청 형식 자체는 바꾸지 않는다. Controller는 HTTP 상태와 응답 포장만 담당한다.

```java
package com.zimpic.backend.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import io.swagger.v3.oas.annotations.Parameter;

import com.zimpic.backend.dto.response.ApiResponse;
import com.zimpic.backend.dto.response.vision.VisionUploadResponse;
import com.zimpic.backend.service.VisionService;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/vision")
@RequiredArgsConstructor
public class VisionController {
    private final VisionService visionService;

    @PostMapping(path = {"", "/"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VisionUploadResponse> upload(
        @Parameter(
            description = "방 목록을 JSON 배열 문자열로 입력합니다. file_index는 files의 순서(0부터 시작)입니다. 예: [{\"room_type\":\"LIVING\",\"file_index\":0}]",
            example = "[{\"room_type\":\"LIVING\",\"file_index\":0}]"
        )
        @RequestPart("rooms") String rooms,
        @RequestPart("files") List<MultipartFile> files
    ) {
        // 처리 결과를 공통 성공 응답 형식으로 감싼다.
        return ApiResponse.success(visionService.analyze(rooms, files));
    }
}
```

Spring이 Service의 생성자 의존성을 Bean으로 연결한다. `@RequiredArgsConstructor`는 Lombok이 `final` 필드의 생성자를 만든다. `path = {"", "/"}`는 끝 슬래시가 있는 기존 React 호출과 슬래시 없는 호출을 모두 받는다.

## 11. 완성한 뒤 단계별로 검증한다

### 11.1 컴파일과 설정

모든 파일을 완성한 뒤 PowerShell에서 실행한다.

```powershell
cd spring-backend
.\gradlew.bat compileJava
```

실패하면 첫 Java 컴파일 오류의 파일·줄을 확인한다. 특히 패키지 경로, 메서드의 클래스 내부 위치, Lombok 접근자 이름을 확인한다. `compileJava`는 DB나 FastAPI를 실행하지 않아도 컴파일 자체를 검증할 수 있다.

### 11.2 의미 있는 테스트

단위 테스트는 외부 서버 없이 `VisionService`의 검증과 실패 파일 경로·로그 호출을 확인한다. 다음은 `src/test/java/com/zimpic/backend/service/VisionServiceTest.java`의 예제다. 실제 DB 독립 트랜잭션과 만료 파일 삭제는 별도 통합 테스트에서 검증한다.

```java
package com.zimpic.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import tools.jackson.databind.ObjectMapper;
import com.zimpic.backend.client.yolo.YoloClient;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import com.zimpic.backend.service.ImageStorageService.StoredImage;

class VisionServiceTest {
    // 외부 시스템을 호출하지 않고 Service의 분기와 정리 동작을 검증한다.
    private final ImageStorageService storage = mock(ImageStorageService.class);
    private final ImageFileValidator validator = mock(ImageFileValidator.class);
    private final YoloClient yolo = mock(YoloClient.class);
    private final VisionPersistenceService persistence =
        mock(VisionPersistenceService.class);
    private final VisionLogService logs = mock(VisionLogService.class);
    private final VisionService service = new VisionService(
        new ObjectMapper(), validator, storage, yolo, persistence, logs
    );

    @Test
    void rejectsUnsupportedImageBeforeSideEffects() {
        // 지원하지 않는 형식은 파일 저장이나 추론 전에 거부한다.
        MockMultipartFile file = new MockMultipartFile(
            "files", "room.gif", "image/gif", new byte[] {1, 2, 3}
        );
        when(validator.validate(file)).thenThrow(
            new BusinessException(ErrorCode.UNSUPPORTED_IMAGE_TYPE));
        BusinessException error = assertThrows(BusinessException.class,
            () -> service.analyze(
                "[{\"room_type\":\"LIVING\",\"file_index\":0}]", List.of(file)));

        assertEquals(ErrorCode.UNSUPPORTED_IMAGE_TYPE, error.errorCode());
        verifyNoInteractions(storage, yolo, persistence);
        verify(logs).recordFailure(any(UUID.class), eq("LIVING"), eq(0),
            eq("IMAGE_VALIDATION"), eq(error), isNull());
    }

    @Test
    void retainsStoredFileAndRecordsReasonWhenInferenceFails() {
        // 추론에 실패하면 완성된 파일을 그대로 두고 원인과 파일명을 기록한다.
        MockMultipartFile file = new MockMultipartFile(
            "files", "room.jpg", "image/jpeg", new byte[] {1, 2, 3}
        );
        when(validator.validate(file)).thenReturn(".jpg");
        Path path = Path.of("uploads/vision/test.jpg");
        when(storage.store(file, ".jpg")).thenReturn(
            new StoredImage(path, "/media/vision/test.jpg", "room.jpg"));
        when(yolo.inference(file)).thenThrow(
            new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT));

        assertThrows(BusinessException.class, () -> service.analyze(
            "[{\"room_type\":\"LIVING\",\"file_index\":0}]", List.of(file)));

        verify(logs).recordFailure(any(UUID.class), eq("LIVING"), eq(0),
            eq("INFERENCE"), any(BusinessException.class), eq("test.jpg"));
        verifyNoInteractions(persistence);
    }
}
```

`VisionServiceTest`는 검증기를 가짜로 바꾸어 **검증이 저장·추론보다 먼저 호출되는지** 확인한다. 실제 파일 바이트 판별은 별도 `ImageFileValidatorTest`에서 확인한다. 다음 두 테스트는 유효한 JPEG와, MIME만 JPEG인 텍스트 파일을 구별한다. `inference-test.jpg`는 실제 JPEG 샘플이어야 한다.

```java
package com.zimpic.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockMultipartFile;

import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

class ImageFileValidatorTest {
    private final ImageFileValidator validator =
        new ImageFileValidator(10 * 1024 * 1024, 4096, 4096);

    @Test
    void acceptsRealJpeg() throws Exception {
        ClassPathResource image = new ClassPathResource("images/inference-test.jpg");
        MockMultipartFile file = new MockMultipartFile(
            "files", "room.jpg", "image/jpeg", image.getInputStream());
        assertEquals(".jpg", validator.validate(file));
    }

    @Test
    void rejectsTextDisguisedAsJpeg() {
        MockMultipartFile file = new MockMultipartFile(
            "files", "room.jpg", "image/jpeg", "not an image".getBytes());
        BusinessException error = assertThrows(BusinessException.class,
            () -> validator.validate(file));
        assertEquals(ErrorCode.IMAGE_INVALID_CONTENT, error.errorCode());
    }
}
```

같은 테스트 클래스에 실제 PNG와 WEBP 정상 샘플, GIF를 `image/jpeg`로 보낸 요청, 손상된 이미지, 4096픽셀을 넘는 이미지, 빈 파일과 10MB 초과 파일을 추가한다. 큰 이미지 테스트는 큰 메모리를 쓰지 않도록 가로 4097픽셀·세로 1픽셀 같은 샘플을 쓴다. WEBP 정상 샘플 테스트는 ImageIO 플러그인이 테스트·운영 실행 환경에 등록되었는지도 확인한다. `VisionService`에서는 범위 밖·중복 `file_index`, 남는 파일, 잘못된 `rooms` JSON을 따로 확인한다. 테스트가 구현 메서드를 그대로 따라 쓰기보다 저장·추론·DB 저장의 경계를 검증하도록 한다.

```powershell
.\gradlew.bat test --tests com.zimpic.backend.service.VisionServiceTest
.\gradlew.bat test --tests com.zimpic.backend.service.ImageFileValidatorTest
```

DB 통합 테스트는 테스트용 PostgreSQL에서 실제 Furniture 정책 행을 준비하고 `VisionPersistenceService`가 `VisionImage`와 `VisionDetection`을 연결해 저장하는지 확인한다. 같은 요청에 에어컨이 있으면 실외기가 바로 뒤에 추가되고 bbox·confidence가 `null`인지 확인한다. 매핑되지 않은 `class_id`도 탐지 행이 누락되지 않고 `furniture_id = null`, YOLO 분류값·bbox·confidence를 보존하는지 확인한다. bbox가 없는 탐지 한 건도 `bbox: null`로 응답하면서 같은 요청의 다른 이미지·탐지는 그대로 응답하는지 확인한다. 테스트가 사용하는 DB는 개발 데이터를 오염시키지 않도록 분리한다. `@Transactional` 테스트는 테스트 변경을 롤백해 데이터가 남지 않게 한다. 이후 Docker 기반 테스트 환경을 만들면 Testcontainers의 PostgreSQL과 `@ServiceConnection`으로 바꿀 수 있다.

Controller 테스트는 multipart의 `rooms`와 반복 `files`로 `POST /api/vision/`을 호출해 **201**, `success=true`, `data.results[0].vision_image_id`와 `image_url`을 확인한다. 10MB 초과 요청이 Service에 도달하기 전에 Spring 파서에서 거절되는 경우 **413**도 확인한다. 파서 단계의 413은 `VisionService`가 실행되지 않으므로, `GlobalExceptionHandler`에서 Vision 경로에 한해 `VisionLogService`로 파일 경로 없는 `MULTIPART_PARSE` 로그를 남기도록 연결한다. 로그 저장 실패는 원래 413 응답을 바꾸지 않고 서버 로그에 기록한다.

14번의 실제 FastAPI 연동이 준비된 환경에서는 이미지 한 장과 두 방 입력으로 통합 확인한다. 성공한 이미지 URL을 브라우저에서 열어 파일을 조회할 수 있어야 한다. 실패 요청에서는 성공용 `VisionImage`·`VisionDetection`이 남지 않고, `VisionLog`에 실패 단계·코드·UUID 파일명이 남으며 완전히 저장된 파일은 `vision.storage-root`에 있어야 한다. 파일 저장 중 오류라면 불완전한 파일은 남지 않아야 한다.

### 11.3 직접 호출 예시

PowerShell의 `curl.exe`로 단일 방 요청을 보낼 수 있다. 파일 경로는 실제 테스트 이미지로 바꾼다.

```powershell
curl.exe -i -X POST http://localhost:8080/api/vision/ -F 'rooms=[{"room_type":"LIVING","file_index":0}]' -F 'files=@src/test/resources/images/inference-test.jpg;type=image/jpeg'
```

201 응답의 `image_url`을 열어 200과 이미지 본문이 나오는지 확인한다. 파일 경로, PostgreSQL 비밀번호, FastAPI 실행 상태가 준비되지 않았다면 컴파일과 외부 의존성이 없는 테스트부터 실행한다.

## 12. React 연결과 완료 기준

Spring의 성공 응답은 `ApiResponse` 때문에 기존 Django 응답보다 `data`가 한 단계 깊다. React 연결 단계에서 `frontend/src/services/visionApi.js`의 반환을 다음처럼 바꾸고, `estimateStore.js`가 받는 값은 기존과 같이 `{ results: [...] }`가 되게 한다.

```js
const response = await axios.post("/api/vision/", formData);
// 공통 응답의 data를 꺼내 화면에는 { results: [...] }를 전달한다.
return response.data.data;
```

이는 FastAPI의 `/inferences` 응답을 바꾸는 작업이 아니다. 또한 16번 견적 API는 별도로 `estimateApi.js`에서 같은 공통 응답을 풀어야 한다.

React 연결 시에는 `furniture_id: null`, `bbox: null`, 두 값이 모두 있는 경우, `detections: []`를 각각 확인한다. `frontend/src/store/estimateStore.js`의 `name_kr`·`furniture_id` 매핑, `DetectedItemRow.jsx`의 목록 표시, `RoomCoverImage.jsx`의 bbox 표시, `AICheckPage.jsx`의 다음 단계 조건을 이 응답 계약에 맞춰 검토한다. 현재 `calculateResult()`는 `furnitureId == null`인 항목을 견적 요청에서 제외하고, `RoomCoverImage.jsx`는 bbox가 없는 항목의 박스를 그리지 않는다. 누락된 값의 표시 문구와 선택 방식은 프론트 연결 시 정한다.

다음 항목을 모두 확인하면 15번을 완료한다.

- `/api/vision/`이 multipart 필드명 `rooms`와 반복 `files`를 받아 201을 반환한다.
- 저장 전에 JPEG·PNG·WEBP 실제 내용과 픽셀 크기를 검증하며, MIME만 바꾼 파일·손상 이미지·초과 크기는 저장하거나 추론하지 않고 거부한다.
- 결과의 `data.results`에 방 순서, 이미지 URL, 가구 정보와 bbox가 기존 이름으로 들어간다.
- `class_id`가 정책 Furniture에 연결되고 에어컨의 실외기가 자동 추가된다.
- Furniture나 bbox가 없는 개별 탐지도 누락되지 않고 해당 필드가 `null`로 저장·응답된다. 다른 이미지와 탐지의 응답은 유지된다.
- 성공 이미지 URL을 실제로 열 수 있고, 실패 요청 뒤에는 성공 결과 대신 `VisionLog`와 같은 저장 폴더의 완성 이미지가 남는다.
- 컴파일, 검증·저장·HTTP 테스트와 준비된 환경의 FastAPI 통합 확인이 통과한다.
- React 화면에서 탐지 목록과 bbox가 보이고 다음 견적 단계로 이동할 수 있다.

다음 작업은 [상세가이드 4의 16번 견적 기능 이전](04-spring-boot.md#16-견적-기능-이전)이다. 그때에는 Django 결과를 그대로 옮기기 전에 `docs/04-estimate-policy.md`와 프론트 요청·표시 방식의 불일치를 먼저 해결한다.
