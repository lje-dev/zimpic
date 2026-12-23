package com.zimpic.backend.client.yolo.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString
@NoArgsConstructor
public class BoundingBoxResponse {
  private double x;
  private double y;
  private double width;
  private double height;
}
