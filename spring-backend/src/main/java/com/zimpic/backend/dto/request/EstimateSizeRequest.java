package com.zimpic.backend.dto.request;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@Getter
@Setter
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class EstimateSizeRequest {

  @NotNull
  @DecimalMin(value = "0", inclusive = false)
  private BigDecimal widthCm;

  @NotNull
  @DecimalMin(value = "0", inclusive = false)
  private BigDecimal depthCm;

  @NotNull
  @DecimalMin(value = "0", inclusive = false)
  private BigDecimal heightCm;
}
