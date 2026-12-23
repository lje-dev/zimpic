package com.zimpic.backend.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@Getter
@Setter
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class EstimateItemRequest {

  @NotNull
  @Positive
  private Long furnitureId;

  @NotNull
  @Valid
  private EstimateSizeRequest sizeCm;

  @NotNull
  private Boolean needsDisassembly;
}
