package com.luckydrop.api.domain.invitationcode.repository;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface InvitationCodeRepository extends JpaRepository<InvitationCode, Long> {

    @Query("""
            SELECT ic
            FROM InvitationCode ic
            JOIN FETCH ic.content c
            WHERE c.id = :contentId
            ORDER BY ic.createdAt DESC
            """)
    List<InvitationCode> findAllByContentId(@Param("contentId") Long contentId);

    Optional<InvitationCode> findByContentIdAndId(Long contentId, Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ic FROM InvitationCode ic WHERE ic.content.id = :contentId AND ic.id = :id")
    Optional<InvitationCode> findByContentIdAndIdForUpdate(@Param("contentId") Long contentId, @Param("id") Long id);

    Optional<InvitationCode> findByContentIdAndCode(Long contentId, String code);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM invitation_codes WHERE content_id = :contentId AND code = :code)",
            nativeQuery = true)
    boolean existsIncludingDeleted(@Param("contentId") Long contentId, @Param("code") String code);

    @Query("""
            SELECT ic
            FROM InvitationCode ic
            JOIN FETCH ic.content c
            WHERE c.code = :contentCode
              AND ic.code = :invitationCode
              AND ic.deletedAt IS NULL
            """)
    Optional<InvitationCode> findByContentCodeAndCodeWithContent(
            @Param("contentCode") String contentCode,
            @Param("invitationCode") String invitationCode
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT ic
            FROM InvitationCode ic
            JOIN FETCH ic.content c
            WHERE c.code = :contentCode
              AND ic.code = :invitationCode
              AND ic.deletedAt IS NULL
            """)
    Optional<InvitationCode> findByContentCodeAndCodeWithLock(
            @Param("contentCode") String contentCode,
            @Param("invitationCode") String invitationCode
    );
}
