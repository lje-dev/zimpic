package com.zimpic.backend.dto.request;

import java.util.List;

import com.zimpic.backend.entity.type.MoveType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@Getter
@Setter
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class EstimateCreateRequest {

  @NotNull
  private MoveType moveType;

  @NotNull
  @Min(1)
  private Integer area;

  @NotBlank
  private String originAddress;

  @NotNull
  @Min(0)
  private Integer originFloor;

  @NotNull
  private Boolean originHasElevator;

  @NotNull
  private Boolean originUseLadder;

  @Pattern(regexp = "(?s).*\\S.*")
  private String destAddress;

  @Min(0)
  private Integer destFloor;

  private Boolean destHasElevator;

  private Boolean destUseLadder;

  @NotEmpty
  @Valid
  private List<@NotNull EstimateRoomRequest> rooms;
}
