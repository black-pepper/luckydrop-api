package com.luckydrop.api.domain.versus.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "versus_options")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusOption {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long contentId;
    private int ordinal;
    @Column(nullable = false, length = 40)
    private String label;

    public VersusOption(Long contentId, int ordinal, String label) {
        this.contentId = contentId;
        this.ordinal = ordinal;
        this.label = label;
    }
}
