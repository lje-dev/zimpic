package com.zimpic.backend.client.yolo.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString
@NoArgsConstructor
public class DetectionResponse {

  @JsonProperty("class_id")
  private int classId;

  @JsonProperty("class_name")
  private String className;

  private double confidence;

  private BoundingBoxResponse bbox;

}
