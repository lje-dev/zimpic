package com.zimpic.backend.client.yolo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zimpic.backend.client.yolo.dto.FastApiHealthResponse;
import com.zimpic.backend.client.yolo.dto.InferenceResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

@SpringBootTest
public class YoloClientIntegrationTest {

  @Autowired
  private YoloClient yoloClient;

  @Test
  void callsFastApiHealth(){
    FastApiHealthResponse response = yoloClient.health();

    assertNotNull(response);
    assertEquals("ok", response.getStatus());
  }

  @Test
  void uploadsImageToFastApiInference() throws Exception {
    // src/test/resources는 테스트 실행 시 classpath의 루트가 됨
    ClassPathResource imageResource = new ClassPathResource("/images/inference-test.jpg");

    MockMultipartFile imageFile = new MockMultipartFile(
        "file",
        "inference-test.jpg",
        MediaType.IMAGE_JPEG_VALUE,
        imageResource.getInputStream()
    );

    InferenceResponse response = yoloClient.inference(imageFile);

    assertNotNull(response);
    assertNotNull(response.getModelVersion());
    assertNotNull(response.getDetections());
  }
}
