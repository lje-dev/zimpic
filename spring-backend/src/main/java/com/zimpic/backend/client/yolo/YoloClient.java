package com.zimpic.backend.client.yolo;

import com.zimpic.backend.client.yolo.dto.FastApiHealthResponse;
import com.zimpic.backend.client.yolo.dto.InferenceResponse;
import com.zimpic.backend.exception.BusinessException;
import com.zimpic.backend.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import javax.print.attribute.standard.Media;
import java.io.IOError;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;

@Slf4j
@Component
@AllArgsConstructor
public class YoloClient {

  private final RestClient yoloRestClient;

  public FastApiHealthResponse health() {
    try {
      log.info("[YOLO health] Request");

      // Fast API (yolo.base-url/health)로 요청 한 뒤 응답 객체를 저장
      FastApiHealthResponse response = yoloRestClient
          .get().uri("/health")
          .retrieve() //HTTP응답을 예외로 변환
          .body(FastApiHealthResponse.class);

      // 응답이 없거나 ok가 아닌 경우 외부 api 연결 에러(비지니스 에러) 처리
      if(response == null || !"ok".equals(response.getStatus())) {
        throw new BusinessException(
            ErrorCode.EXTERNAL_API_BAD_RESPONSE
        );
      }

      log.info("[YOLO health] Response={}", response);

      return response;

    } catch (ResourceAccessException exception) {
      throw convertConnectionException(exception);
    } catch (RestClientException exception){
      throw new BusinessException(
          ErrorCode.EXTERNAL_API_BAD_RESPONSE
      );
    }
  }

  public InferenceResponse inference(MultipartFile file) {

    String filename = resolveFilename(file);
    MediaType fileContentType = file.getContentType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(file.getContentType());
    MultipartBodyBuilder bodyBuilder = new MultipartBodyBuilder();

    try {
      bodyBuilder
          .part("file", file.getBytes())
          .filename(filename)
          .contentType(fileContentType);

      log.info("[YOLO inference] Request: inference= filename={}, contentType={}, size={}",
          file.getOriginalFilename(),
          file.getContentType(),
          file.getSize());

      InferenceResponse response = yoloRestClient
          .post().uri("/inferences")
          .contentType(MediaType.MULTIPART_FORM_DATA)
          .body(bodyBuilder.build())
          .retrieve()
          .body(InferenceResponse.class);

      if (response == null || response.getDetections() == null) {
        throw new BusinessException(
            ErrorCode.EXTERNAL_API_BAD_RESPONSE
        );
      }

      log.info("[YOLO inference] Response: modelVersion={}, detections={}",
          response.getModelVersion(),
          response.getDetections());

      return response;

    } catch (ResourceAccessException exception) {
      throw convertConnectionException(exception);
    }  catch (IOException exception) {
      throw new BusinessException(
          ErrorCode.FILE_READ_FAILED,
          exception
      );
    } catch (RestClientException exception) {
      throw new BusinessException(
          ErrorCode.EXTERNAL_API_BAD_RESPONSE,
          exception
      );
    }
  }


  private String resolveFilename(MultipartFile file) {
    String originalFilename = file.getOriginalFilename();

    if (originalFilename != null && !originalFilename.isBlank()){
      return originalFilename;
    }

    String contentType = file.getContentType();
    if (contentType == null) {
      return "upload";
    }

    String filename;
    switch (file.getContentType()) {
      case "image/png" :
        filename = "upload.png";
        break;
      case "image/webp" :
        filename = "upload.webp";
        break;
      case "image/jpeg" :
        filename = "upload.jpeg";
        break;
      default :
        filename = "upload.bin";
        break;
    }
    return filename;
  }

  private BusinessException convertConnectionException(ResourceAccessException exception) {
    if(hasTimeoutCause(exception)) {
      return new BusinessException(ErrorCode.EXTERNAL_API_TIMEOUT);
    }
    return new BusinessException(ErrorCode.EXTERNAL_API_BAD_RESPONSE);
  }

  // timeout예외 인지 판별하는 메서드
  private boolean hasTimeoutCause(Throwable throwable) {
    Throwable cause = throwable;
    while(cause != null) {
      if(cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
        return true;
      }
      cause = cause.getCause();
    }
    return false;
  }
}
