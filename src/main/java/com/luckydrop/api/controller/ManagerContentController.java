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
@RequestMapping("/api/manage/contents")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class ManagerContentController {

    private final ManagerContentService managerContentService;

    @Operation(operationId = "createContent", summary = "콘텐츠 생성",
            description = "제목은 필수이며 설명과 시작·종료 시각은 각각 선택 사항이다. "
                    + "VS 콘텐츠는 detail.mode만으로 만들고 VS 설정에서 밸런스 질문 또는 월드컵 후보를 저장한다.")
    @PostMapping
    public ResponseEntity<ApiResponse<ManagerContentResponse>> create(
            @RequestBody @Valid ManagerContentCreateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.create(request)));
    }

    @Operation(operationId = "getManagedContent", summary = "소유 콘텐츠 상세 조회")
    @GetMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentDetailResponse>> getDetail(
            @PathVariable @NotBlank String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.getDetail(contentCode)));
    }

    @Operation(operationId = "getManagedContents", summary = "소유 콘텐츠 목록 조회")
    @GetMapping
    public ResponseEntity<ApiResponse<List<ManagerContentResponse>>> getContents() {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.getContents()));
    }

    @Operation(operationId = "updateContent", summary = "콘텐츠 수정", description = "전체 수정이며 날짜를 생략하거나 null로 지정하면 해당 날짜가 해제된다. 제목은 필수이며 설명과 시작·종료 시각은 각각 선택 사항이다.")
    @PutMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentResponse>> update(
            @PathVariable @NotBlank String contentCode,
            @RequestBody @Valid ManagerContentUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.update(contentCode, request)));
    }

    @Operation(operationId = "deleteContent", summary = "콘텐츠 삭제")
    @DeleteMapping("/{contentCode}")
    public ResponseEntity<ApiResponse<ManagerContentDeleteResponse>> delete(
            @PathVariable @NotBlank String contentCode) {
        return ResponseEntity.ok(ApiResponse.ok(managerContentService.delete(contentCode)));
    }
}
