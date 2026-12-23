package com.zimpic.backend.client.yolo.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.List;

@Getter
@Setter
@ToString
@NoArgsConstructor
public class InferenceResponse {

  @JsonProperty("model_version")
  private String modelVersion;

  private List<DetectionResponse> detections;
}
