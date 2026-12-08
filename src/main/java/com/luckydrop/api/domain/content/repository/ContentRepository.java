package com.luckydrop.api.domain.content.repository;

import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ContentRepository extends JpaRepository<Content, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Content c WHERE c.code = :code")
    Optional<Content> findByCodeForUpdate(@Param("code") String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Content c WHERE c.code = :code AND c.type = :type")
    Optional<Content> findByCodeAndTypeForUpdate(@Param("code") String code, @Param("type") ContentType type);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Content c WHERE c.id = :id")
    Optional<Content> findByIdForUpdate(@Param("id") Long id);

    boolean existsByCode(String code);

    boolean existsByCodeAndType(String code, ContentType type);

    @Query("SELECT c FROM Content c LEFT JOIN FETCH c.user WHERE c.code = :code")
    Optional<Content> findByCodeWithUser(@Param("code") String code);

    @Query("""
            SELECT c
            FROM Content c
            LEFT JOIN FETCH c.user
            WHERE c.user.id = :userId
            ORDER BY c.createdAt DESC, c.id DESC
            """)
    List<Content> findAllActiveByUserIdWithUser(@Param("userId") Long userId);
}
