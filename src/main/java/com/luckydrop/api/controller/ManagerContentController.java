package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentCreateRequest;
import com.luckydrop.api.domain.content.dto.ManagerContentDeleteResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentDetailResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentUpdateRequest;
import com.luckydrop.api.service.ManagerContentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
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
@RequestMapping("/api/manage/contents")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ManagerContentController {

    private final ManagerContentService managerContentService;

    @Operation(operationId = "create", summary = "콘텐츠 생성", description = "MESSAGEBOX는 제목과 참여 질문이 필수이며 기간은 각각 선택 사항이다.")
    @PostMapping
    public ResponseEntity<ApiResponse<ManagerContentResponse>> create(
            @RequestBody @Valid ManagerContentCreateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.create(request)));
    }

    @Operation(operationId = "getDetail", summary = "소유 콘텐츠 상세 조회")
    @GetMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentDetailResponse>> getDetail(
            @PathVariable String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.getDetail(contentCode)));
    }

    @Operation(operationId = "getContents", summary = "소유 콘텐츠 목록 조회")
    @GetMapping
    public ResponseEntity<ApiResponse<List<ManagerContentResponse>>> getContents() {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.getContents()));
    }

    @Operation(operationId = "update", summary = "콘텐츠 수정", description = "전체 수정이며 날짜를 생략하거나 null로 지정하면 해당 날짜가 해제된다. MESSAGEBOX는 제목과 참여 질문이 필수이며 기간은 각각 선택 사항이다.")
    @PutMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentResponse>> update(
            @PathVariable String contentCode,
            @RequestBody @Valid ManagerContentUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.update(contentCode, request)));
    }

    @Operation(operationId = "delete", summary = "콘텐츠 삭제")
    @DeleteMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentDeleteResponse>> delete(
            @PathVariable String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.delete(contentCode)));
    }
}
