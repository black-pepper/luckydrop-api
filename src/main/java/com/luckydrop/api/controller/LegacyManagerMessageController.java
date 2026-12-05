package com.luckydrop.api.controller;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.message.dto.ManagerMessageResponse;
import com.luckydrop.api.domain.message.dto.MessageSummaryResponse;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Deprecated
@Hidden
@RestController
@RequestMapping("/api/manage/contents/{contentCode}")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class LegacyManagerMessageController {

    private final ManagerMessageController controller;

    @GetMapping("/message-summary")
    public ResponseEntity<ApiResponse<MessageSummaryResponse>> getSummary(@PathVariable String contentCode) {
        return controller.getSummary(contentCode);
    }

    @PostMapping("/message-draws")
    public ResponseEntity<ApiResponse<ManagerMessageResponse>> draw(@PathVariable String contentCode) {
        return controller.draw(contentCode);
    }
}
