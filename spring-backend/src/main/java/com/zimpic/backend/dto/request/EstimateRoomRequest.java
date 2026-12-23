package com.zimpic.backend.dto.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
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
public class EstimateRoomRequest {

  @NotNull
  @Positive
  private Long visionImageId;

  @NotNull
  @Positive
  private Integer sortOrder;

  @NotEmpty
  @Valid
  private List<@NotNull EstimateItemRequest> items;
}
