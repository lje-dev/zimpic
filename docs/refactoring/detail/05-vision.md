# 15. Vision 기능 이전 — 파일별 구현 가이드

이 문서는 [Spring Boot 가이드의 15번](04-spring-boot.md#15-vision-기능-이전)을 풀어 쓴다. 위에서 아래로 진행한다. 한 파일을 열면 그 파일의 코드를 완성한 뒤 다음 파일로 간다. 아래 경로는 `spring-backend/src/main/java/com/zimpic/backend/`을 기준으로 한다.

> 현재 작업 중인 `dto/request/RoomUploadRequest.java`, `service/VisionService.java`, `service/ImageStorageService.java`는 이 가이드의 `dto/request/vision/`, `service/vision/`과 경로가 다르다. 지금 작성한 코드를 그대로 확장하기 전에 패키지와 파일 경로를 어느 쪽으로 통일할지 확인해야 한다. 이 가이드의 기준은 기능별 `vision` 패키지다. 또한 현재 `VisionService`의 `MaxFileSize`/`maxFileSize` 대소문자 불일치와 `parseRooms()`의 중괄호 위치는 컴파일 오류이므로 아래 완성 코드와 비교한다.

## 1. 요청·응답 계약

`POST /api/vision/`은 multipart 요청의 `rooms` JSON 문자열과 반복 `files` 파트를 받는다. `rooms[].file_index`는 `files`의 0부터 시작하는 인덱스다. 성공 상태는 201이며 `ApiResponse`가 결과를 감싼다.

```json
{"success":true,"data":{"results":[{"vision_image_id":1,"room_type":"LIVING","image_url":"http://localhost:8080/media/vision/example.jpg","detections":[]}]}}
```

Spring의 성공 응답만 감싼다. `YoloClient`가 받는 FastAPI 응답 형식은 변경하지 않는다.

## 2. 설정과 오류 처리

`src/main/resources/application.properties`에 다음 값을 둔다. `public-path`는 끝에 `/`가 있어야 파일명을 붙일 수 있다.

```properties
vision.storage-root=${VISION_STORAGE_ROOT:uploads/vision}
vision.public-path=/media/vision/
vision.max-file-size=10485760
spring.servlet.multipart.max-file-size=10MB
spring.servlet.multipart.max-request-size=60MB
```

`ErrorCode`에는 `IMAGE_FILE_REQUIRED`(400), `IMAGE_FILE_TOO_LARGE`(413), `UNSUPPORTED_IMAGE_TYPE`(415), `FILE_STORAGE_FAILED`(500)가 필요하다. 이미 있으면 중복 추가하지 않는다. `GlobalExceptionHandler`에는 multipart 파서가 서비스에 도달하기 전에 던지는 `MaxUploadSizeExceededException`을 413으로 매핑한다. `org.springframework.web.multipart.MaxUploadSizeExceededException`을 import한다.

```java
@ExceptionHandler(MaxUploadSizeExceededException.class)
public ResponseEntity<ErrorResponse> handleMaxUploadSize(
    MaxUploadSizeExceededException exception
) {
    ErrorCode code = ErrorCode.IMAGE_FILE_TOO_LARGE;
    return ResponseEntity.status(code.httpStatus())
        .body(ErrorResponse.of(code, code.defaultMessage()));
}
```

## 3. 요청 DTO — `dto/request/vision/RoomUploadRequest.java`

```java
package com.zimpic.backend.dto.request.vision;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

// Jackson이 기본 생성자로 만들고 setter로 JSON 값을 채운다.
@Getter @Setter @ToString @NoArgsConstructor
public class RoomUploadRequest {
    @JsonProperty("room_type")
    private String roomType;
    @JsonProperty("file_index")
    private Integer fileIndex;
}
```

## 4. 저장 결과 — `service/vision/StoredImage.java`

`Path`는 실패 시 파일을 지우는 데 쓰고, `publicPath`는 DB와 URL에 쓴다. 외부 JSON DTO가 아니므로 Service 패키지에 둔다.

```java
package com.zimpic.backend.service.vision;

import java.nio.file.Path;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter @AllArgsConstructor
public class StoredImage {
    private final Path path;
    private final String publicPath;
    private final String originalFilename;
}
```

## 5. 파일 저장 — `service/vision/ImageStorageService.java`

이 클래스의 `extension`은 뒤의 `VisionService.validateImage()`가 검증해 전달한다. 이 메서드는 전달받은 확장자로 파일을 저장하는 역할만 한다.

```java
package com.zimpic.backend.service.vision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;

@Service
public class ImageStorageService {
    private final Path root;
    private final String publicPath;

    public ImageStorageService(
        @Value("${vision.storage-root}") Path root,
        @Value("${vision.public-path}") String publicPath
    ) {
        this.root = root.toAbsolutePath().normalize();
        this.publicPath = publicPath;
    }

    public StoredImage store(MultipartFile file, String extension) {
        // 사용자가 지정한 이름 대신 UUID를 써서 중복과 경로 문자를 피한다.
        String name = UUID.randomUUID() + extension;
        Path target = root.resolve(name).normalize();
        if (!target.startsWith(root)) {
            throw new BusinessException(ErrorCode.FILE_STORAGE_FAILED);
        }
        try {
            Files.createDirectories(root);
            // CREATE_NEW는 예상치 못한 파일명 충돌에도 기존 파일을 덮지 않는다.
            try (var input = file.getInputStream()) {
                Files.copy(input, target);
            }
            String original = file.getOriginalFilename();
            return new StoredImage(target, publicPath + name,
                original == null ? "" : original);
        } catch (IOException exception) {
            // 부분적으로 생성된 파일도 정리한다.
            deleteQuietly(target);
            throw new BusinessException(ErrorCode.FILE_STORAGE_FAILED, exception);
        }
    }

    public void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 원래 실패 원인을 덮지 않는다. 운영 로그 정책에 따라 정리 실패를 기록한다.
        }
    }
}
```

## 6. 이미지 제공 — `config/VisionWebConfig.java`

```java
package com.zimpic.backend.config;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class VisionWebConfig implements WebMvcConfigurer {
    private final Path root;

    public VisionWebConfig(@Value("${vision.storage-root}") Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 반환한 /media/vision/{UUID}.jpg URL을 실제 저장 디렉터리에 연결한다.
        registry.addResourceHandler("/media/vision/**")
            .addResourceLocations(root.toUri().toString());
    }
}
```

## 7. Entity와 Repository

`VisionImage`에 다음 생성자를 추가한다. `image`에는 로컬 디스크 경로가 아니라 `/media/vision/...` 공개 경로가 들어간다.

```java
public VisionImage(String roomType, String image, String imageFileName) {
    this.roomType = roomType;
    this.image = image;
    this.imageFileName = imageFileName;
}
```

`VisionDetection`에도 생성자를 추가한다. 실외기 자동 항목은 YOLO ID·confidence·bbox가 null이다.

```java
public VisionDetection(VisionImage visionImage, Integer yoloId,
                       String yoloClass, Furniture furniture,
                       BigDecimal confidence, BigDecimal bboxX,
                       BigDecimal bboxY, BigDecimal bboxW, BigDecimal bboxH) {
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

`repository/VisionImageRepository.java`와 `repository/VisionDetectionRepository.java`는 각각 별도 파일이다.

```java
package com.zimpic.backend.repository;
import com.zimpic.backend.entity.VisionImage;
import org.springframework.data.jpa.repository.JpaRepository;
public interface VisionImageRepository extends JpaRepository<VisionImage, Long> {}
```

```java
package com.zimpic.backend.repository;
import com.zimpic.backend.entity.VisionDetection;
import org.springframework.data.jpa.repository.JpaRepository;
public interface VisionDetectionRepository extends JpaRepository<VisionDetection, Long> {}
```

`FurnitureRepository`에는 `findByYoloId(Integer)`와 `findByNameEn(String)`이 필요하다. 현재 두 메서드는 이미 있으므로 다시 작성하지 않는다.

## 8. 다음 파일로 넘어가기 전 확인

여기까지 작성한 뒤 `spring-backend`에서 `./gradlew.bat compileJava`를 실행한다. 이 시점에는 `VisionService`를 아직 추가하지 않았으므로 기존 작성 중인 미완성 `VisionService.java`가 있다면 컴파일이 실패할 수 있다. 9번에서 그 파일을 **전체 코드로 완성한 다음** 컴파일한다. 이후 파일은 [15번 후반부](05-vision-continued.md)에 이어진다.
