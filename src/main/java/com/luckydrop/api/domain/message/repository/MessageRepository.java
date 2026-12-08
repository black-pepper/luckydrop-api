package com.luckydrop.api.domain.message.repository;

import com.luckydrop.api.domain.message.entity.Message;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MessageRepository extends JpaRepository<Message, Long> {

    Optional<Message> findByContentIdAndInvitationCodeId(Long contentId, Long invitationCodeId);

    Optional<Message> findByContentIdAndId(Long contentId, Long id);

    Optional<Message> findByContentIdAndIdAndDeletedAtIsNull(Long contentId, Long id);

    List<Message> findAllByContentIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(Long contentId);

    @Query("""
            SELECT COUNT(m) AS receivedCount, COUNT(m.drawnAt) AS drawnCount
            FROM Message m
            WHERE m.contentId = :contentId AND m.deletedAt IS NULL
            """)
    Totals countLiveMessages(@Param("contentId") Long contentId);

    long countByContentIdAndDeletedAtIsNullAndDrawnAtIsNull(Long contentId);

    @Query(value = """
            SELECT * FROM messages
            WHERE content_id = :contentId AND deleted_at IS NULL AND drawn_at IS NULL
            ORDER BY id LIMIT 1 OFFSET :candidateOffset
            """, nativeQuery = true)
    Message findUndrawnCandidate(@Param("contentId") Long contentId, @Param("candidateOffset") long candidateOffset);

    interface Totals {
        long getReceivedCount();

        long getDrawnCount();
    }
}
