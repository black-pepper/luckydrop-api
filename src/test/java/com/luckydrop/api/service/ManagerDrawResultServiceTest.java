package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.drawresult.dto.ManagerDrawResultResponse;
import com.luckydrop.api.domain.drawresult.dto.DrawResultDeliveryUpdateRequest;
import com.luckydrop.api.domain.drawresult.dto.ManagerDrawResultSearchCondition;
import com.luckydrop.api.domain.drawresult.entity.DrawResult;
import com.luckydrop.api.domain.drawresult.repository.DrawResultRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.reward.entity.Reward;
import com.luckydrop.api.domain.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ManagerDrawResultServiceTest {

    @Mock
    private DrawResultRepository drawResultRepository;

    @Mock
    private ContentRepository contentRepository;

    @Mock
    private CurrentUserService currentUserService;

    @InjectMocks
    private ManagerDrawResultService managerDrawResultService;

    @Test
    void 본인_소유_콘텐츠의_추첨_결과_목록을_조회할_수_있다() {
        User owner = createUser(1L);
        Content content = createContent("CONTENT-001", owner);
        InvitationCode invitationCode = createInvitationCode("INVITE-001", "참가자A", content);
        DrawResult drawResult = createDrawResult(10L, content, invitationCode, false);
        ManagerDrawResultSearchCondition condition = new ManagerDrawResultSearchCondition();
        PageRequest pageable = PageRequest.of(0, 20);

        when(contentRepository.findByCodeWithUser("CONTENT-001")).thenReturn(Optional.of(content));
        when(currentUserService.isContentOwner(content)).thenReturn(true);
        when(drawResultRepository.searchManagerDrawResults("CONTENT-001", condition, pageable))
                .thenReturn(new PageImpl<>(List.of(drawResult), pageable, 1));

        Page<ManagerDrawResultResponse> results = managerDrawResultService.getManagerDrawResults("CONTENT-001", condition, pageable);

        assertThat(results.getContent()).hasSize(1);
        assertThat(results.getTotalElements()).isEqualTo(1);
        assertThat(results.getContent().getFirst().getDrawResultId()).isEqualTo(10L);
        assertThat(results.getContent().getFirst().getInvitationCode()).isEqualTo("INVITE-001");
        assertThat(results.getContent().getFirst().getInvitationCodeName()).isEqualTo("참가자A");
        assertThat(results.getContent().getFirst().isDelivered()).isFalse();
    }

    @Test
    void 타인_소유_콘텐츠의_추첨_결과_조회는_차단된다() {
        User currentUser = createUser(1L);
        User otherUser = createUser(2L);
        Content otherContent = createContent("CONTENT-002", otherUser);
        ManagerDrawResultSearchCondition condition = new ManagerDrawResultSearchCondition();
        PageRequest pageable = PageRequest.of(0, 20);

        when(contentRepository.findByCodeWithUser("CONTENT-002")).thenReturn(Optional.of(otherContent));
        when(currentUserService.isContentOwner(otherContent)).thenReturn(false);

        assertThatThrownBy(() -> managerDrawResultService.getManagerDrawResults("CONTENT-002", condition, pageable))
                .isInstanceOf(DrawEventException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTENT_NOT_FOUND);
    }

    @Test
    void 지급_여부를_수정할_수_있다() {
        User owner = createUser(1L);
        Content content = createContent("CONTENT-001", owner);
        InvitationCode invitationCode = createInvitationCode("INVITE-001", "참가자A", content);
        DrawResult drawResult = createDrawResult(10L, content, invitationCode, false);
        DrawResultDeliveryUpdateRequest request = new DrawResultDeliveryUpdateRequest();
        ReflectionTestUtils.setField(request, "delivered", true);

        when(contentRepository.findByCodeForUpdate("CONTENT-001")).thenReturn(Optional.of(content));
        when(currentUserService.isContentOwner(content)).thenReturn(true);
        when(drawResultRepository.findByContentIdAndId(1L, 10L)).thenReturn(Optional.of(drawResult));

        ManagerDrawResultResponse response = managerDrawResultService.updateDeliveryStatus("CONTENT-001", 10L, request);

        assertThat(response.isDelivered()).isTrue();
    }

    @Test
    void 존재하지_않는_추첨_결과_수정_시_예외가_발생한다() {
        User owner = createUser(1L);
        Content content = createContent("CONTENT-001", owner);
        when(contentRepository.findByCodeForUpdate("CONTENT-001")).thenReturn(Optional.of(content));
        when(currentUserService.isContentOwner(content)).thenReturn(true);
        when(drawResultRepository.findByContentIdAndId(1L, 999L)).thenReturn(Optional.empty());

        DrawResultDeliveryUpdateRequest request = new DrawResultDeliveryUpdateRequest();
        ReflectionTestUtils.setField(request, "delivered", true);

        assertThatThrownBy(() -> managerDrawResultService.updateDeliveryStatus("CONTENT-001", 999L, request))
                .isInstanceOf(DrawEventException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DRAW_RESULT_NOT_FOUND);
    }

    @Test
    void 타인_소유_콘텐츠의_추첨_결과_지급_여부_수정은_차단된다() {
        User currentUser = createUser(1L);
        User otherUser = createUser(2L);
        Content otherContent = createContent("CONTENT-002", otherUser);
        DrawResultDeliveryUpdateRequest request = new DrawResultDeliveryUpdateRequest();
        ReflectionTestUtils.setField(request, "delivered", true);

        when(contentRepository.findByCodeForUpdate("CONTENT-002")).thenReturn(Optional.of(otherContent));
        when(currentUserService.isContentOwner(otherContent)).thenReturn(false);

        assertThatThrownBy(() -> managerDrawResultService.updateDeliveryStatus("CONTENT-002", 10L, request))
                .isInstanceOf(DrawEventException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTENT_NOT_FOUND);
    }

    private User createUser(Long id) {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Content createContent(String code, User user) {
        Content content = new Content(code, ContentType.DRAW, user, "Lucky Drop", "Event description");
        ReflectionTestUtils.setField(content, "id", 1L);
        ReflectionTestUtils.setField(content, "createdAt", OffsetDateTime.parse("2026-04-01T10:00:00+09:00"));
        return content;
    }

    private InvitationCode createInvitationCode(String code, String name, Content content) {
        InvitationCode invitationCode = new InvitationCode(code, name, content, 3, null);
        ReflectionTestUtils.setField(invitationCode, "id", 1L);
        return invitationCode;
    }

    private DrawResult createDrawResult(Long id, Content content, InvitationCode invitationCode, boolean delivered) {
        Reward reward = new Reward("경품", "설명", 1, null, 5, null, true, true, content);
        ReflectionTestUtils.setField(reward, "id", 100L);

        DrawResult drawResult = DrawResult.builder()
                .content(content)
                .invitationCode(invitationCode)
                .reward(reward)
                .drawNo(1)
                .build();
        ReflectionTestUtils.setField(drawResult, "id", id);
        ReflectionTestUtils.setField(drawResult, "delivered", delivered);
        return drawResult;
    }
}
