package com.luckydrop.api.domain.versus.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Entity
@Table(name = "versus_admissions")
@IdClass(VersusAdmission.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusAdmission {
    @Id
    private Long contentId;
    @Id
    private Long invitationId;

    public VersusAdmission(Long contentId, Long invitationId) {
        this.contentId = contentId;
        this.invitationId = invitationId;
    }

    public record Key(Long contentId, Long invitationId) implements Serializable {
    }
}
