package com.zimpic.backend.client.yolo.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@NoArgsConstructor
@ToString
public class FastApiHealthResponse {
  // FastAPI의 {"status":"ok"}에서 status 값을 받기
  private String status;
}
