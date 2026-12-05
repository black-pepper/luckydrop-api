package com.luckydrop.api.domain.content.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.message.entity.SubmissionStatus;
import com.luckydrop.api.domain.content.entity.ContentType;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
public class ParticipantContentDetailResponse {

    private final String code;
    private final ContentType type;
    private final String title;
    private final String description;
    private final OffsetDateTime createdAt;
    private final OffsetDateTime startAt;
    private final OffsetDateTime endAt;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final SubmissionStatus submissionStatus;

    public ParticipantContentDetailResponse(Content content) {
        this(content, null);
    }

    public ParticipantContentDetailResponse(Content content, SubmissionStatus submissionStatus) {
        this.submissionStatus = submissionStatus;
        this.code = content.getCode();
        this.type = content.getType();
        this.title = content.getTitle();
        this.description = content.getDescription();
        this.createdAt = content.getCreatedAt();
        this.startAt = content.getStartAt();
        this.endAt = content.getEndAt();
    }
}
