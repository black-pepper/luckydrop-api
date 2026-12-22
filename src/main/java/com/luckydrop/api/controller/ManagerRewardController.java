package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.reward.dto.ManagerRewardResponse;
import com.luckydrop.api.domain.reward.dto.RewardBatchCreateRequest;
import com.luckydrop.api.domain.reward.dto.RewardBatchUpdateRequest;
import com.luckydrop.api.domain.reward.dto.RewardUpdateRequest;
import com.luckydrop.api.service.ManagerRewardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/manage/contents/{contentCode}/draw/rewards")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ManagerRewardController {

    private final ManagerRewardService managerRewardService;

    @Operation(operationId = "getRewardsByContent", summary = "관리자 보상 목록 조회")
    @GetMapping
    public ResponseEntity<ApiResponse<List<ManagerRewardResponse>>> getRewardsByContent(
            @PathVariable @NotBlank String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.getRewardsByContent(contentCode)));
    }

    @Operation(operationId = "getReward", summary = "관리자 보상 상세 조회")
    @GetMapping("/{rewardId}")
    public ResponseEntity<ApiResponse<ManagerRewardResponse>> getReward(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long rewardId) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.getReward(contentCode, rewardId)));
    }

    @Operation(operationId = "createReward", summary = "보상 생성")
    @PostMapping
    public ResponseEntity<ApiResponse<ManagerRewardResponse>> createReward(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid RewardUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.createReward(contentCode, request)));
    }

    @Operation(operationId = "updateReward", summary = "보상 수정")
    @PutMapping("/{rewardId}")
    public ResponseEntity<ApiResponse<ManagerRewardResponse>> updateReward(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long rewardId,
            @RequestBody @Valid RewardUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.updateReward(contentCode, rewardId, request)));
    }

    @Operation(operationId = "updateRewards", summary = "보상 일괄 수정")
    @PutMapping("/batch")
    public ResponseEntity<ApiResponse<List<ManagerRewardResponse>>> updateRewards(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid RewardBatchUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.updateRewards(contentCode, request)));
    }

    @Operation(operationId = "createRewards", summary = "보상 일괄 생성")
    @PostMapping("/batch")
    public ResponseEntity<ApiResponse<List<ManagerRewardResponse>>> createRewards(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid RewardBatchCreateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerRewardService.createRewards(contentCode, request)));
    }

    @Operation(operationId = "deleteAllRewardsByContent", summary = "콘텐츠의 전체 보상 삭제")
    @DeleteMapping("/batch")
    public ResponseEntity<ApiResponse<Void>> deleteAllRewardsByContent(
            @PathVariable @NotBlank String contentCode) {
        managerRewardService.deleteAllRewardsByContent(contentCode);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(operationId = "deleteReward", summary = "보상 삭제")
    @DeleteMapping("/{rewardId}")
    public ResponseEntity<ApiResponse<Void>> deleteReward(
            @PathVariable @NotBlank String contentCode,
            @PathVariable Long rewardId) {
        managerRewardService.deleteReward(contentCode, rewardId);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
