package com.luckydrop.api.domain.versus.repository;

import com.luckydrop.api.domain.versus.entity.*;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class VersusRepository {
    private static final String DEADLINES = """
            (g.status = IN_PROGRESS and g.lastActionAt <= :pauseCutoff)
            or (g.status = PAUSED and g.pausedAt <= :completeCutoff)
            or (g.status = COMPLETED and g.completedAt <= :retentionCutoff
                and exists (select 1 from VersusOption o where o.contentId = g.contentId))
            """;

    private final EntityManager em;

    public VersusGame game(long contentId, boolean lock) {
        return em.find(VersusGame.class, contentId, lock ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE);
    }

    public void detach(VersusGame game) {
        em.detach(game);
    }

    public void clearSnapshot() {
        em.clear();
    }

    public <T> T insert(T entity) {
        em.persist(entity);
        return entity;
    }

    public void flush() {
        em.flush();
    }

    public List<VersusOption> options(long contentId) {
        return em.createQuery("from VersusOption where contentId = :id order by ordinal", VersusOption.class)
                .setParameter("id", contentId).getResultList();
    }

    public List<VersusMatch> matches(long contentId) {
        return em.createQuery("from VersusMatch where contentId = :id order by roundNo desc, slotNo", VersusMatch.class)
                .setParameter("id", contentId).getResultList();
    }

    public VersusMatch slot(long contentId, int round, int slot) {
        return em.createQuery("from VersusMatch where contentId = :id and roundNo = :round and slotNo = :slot",
                        VersusMatch.class)
                .setParameter("id", contentId).setParameter("round", round).setParameter("slot", slot).getSingleResult();
    }

    public VersusMatch match(long contentId, UUID code) {
        return em.createQuery("from VersusMatch where contentId = :id and code = :code", VersusMatch.class)
                .setParameter("id", contentId).setParameter("code", code).getSingleResultOrNull();
    }

    public VersusMatch current(VersusGame game) {
        Long id = game.getCurrentMatchId();
        return id == null ? null : em.find(VersusMatch.class, id);
    }

    public VersusVote vote(long matchId, long invitationId) {
        return em.find(VersusVote.class, new VersusVote.Key(matchId, invitationId));
    }

    public record Counts(long a, long b) {
    }

    public Counts counts(long matchId) {
        var rows = em.createQuery("""
                select side, count(*) from VersusVote
                where matchId = :id and side is not null group by side
                """, Object[].class).setParameter("id", matchId).getResultList();
        long a = 0;
        long b = 0;
        for (Object[] row : rows) {
            if (row[0] == Side.A) {
                a = (Long) row[1];
            } else {
                b = (Long) row[1];
            }
        }
        return new Counts(a, b);
    }

    public void deleteVotesForMatch(long matchId) {
        em.createQuery("delete from VersusVote where matchId = :id").setParameter("id", matchId).executeUpdate();
    }

    public boolean admitted(long contentId, long invitationId) {
        return em.find(VersusAdmission.class, new VersusAdmission.Key(contentId, invitationId)) != null;
    }

    public boolean hasValidParticipant(long contentId, Set<Long> invitationIds, OffsetDateTime now) {
        return !invitationIds.isEmpty() && em.createQuery("""
                select 1 from InvitationCode i where i.content.id = :contentId and i.id in :ids
                and i.active = true and (i.expiresAt is null or i.expiresAt > :now)
                """, Integer.class).setParameter("contentId", contentId).setParameter("ids", invitationIds)
                .setParameter("now", now).setMaxResults(1).getResultList().size() == 1;
    }

    public VersusChat receipt(long invitationId, UUID requestId) {
        return em.createQuery("from VersusChat where invitationId = :id and requestId = :requestId", VersusChat.class)
                .setParameter("id", invitationId).setParameter("requestId", requestId).getSingleResultOrNull();
    }

    public VersusChat chat(long contentId, UUID code) {
        return em.createQuery("from VersusChat where contentId = :id and code = :code", VersusChat.class)
                .setParameter("id", contentId).setParameter("code", code).getSingleResultOrNull();
    }

    public OffsetDateTime lastChat(long invitationId) {
        return em.createQuery("select max(createdAt) from VersusChat where invitationId = :id", OffsetDateTime.class)
                .setParameter("id", invitationId).getSingleResult();
    }

    public List<VersusChat> visibleChats(long matchId, Side side, Long before, int limit) {
        String cursor = before == null ? "" : " and id < :before";
        var query = em.createQuery("""
                from VersusChat where matchId = :id and side = :side and hiddenAt is null
                """ + cursor + " order by id desc", VersusChat.class)
                .setParameter("id", matchId).setParameter("side", side).setMaxResults(limit);
        if (before != null) {
            query.setParameter("before", before);
        }
        return query.getResultList();
    }

    public record Nickname(Side side, String name) {
    }

    public List<Nickname> liveNicknames(long matchId) {
        // Approved selections survive access revocation. Use the current display name even for soft-deleted codes.
        List<?> rows = em.createNativeQuery("""
                select v.side, i.name from versus_votes v join invitation_codes i on i.id = v.invitation_id
                where v.match_id = :id and v.side is not null order by i.name, i.id
                """, Object[].class).setParameter("id", matchId).getResultList();
        return rows.stream().map(Object[].class::cast)
                .map(row -> new Nickname(Side.valueOf(row[0].toString()), (String) row[1])).toList();
    }

    public record Author(Long id, String name) {
    }

    public List<Author> authors(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<?> rows = em.createNativeQuery("select id, name from invitation_codes where id in (:ids)", Object[].class)
                .setParameter("ids", ids).getResultList();
        return rows.stream().map(Object[].class::cast)
                .map(row -> new Author(((Number) row[0]).longValue(), (String) row[1])).toList();
    }

    public void deleteConfiguration(long contentId) {
        deleteMatches(contentId);
        deleteOptions(contentId);
    }

    public void deleteAdmissions(long contentId) {
        em.createQuery("delete from VersusAdmission where contentId = :id").setParameter("id", contentId).executeUpdate();
    }

    public void purge(long contentId) {
        em.createQuery("delete from VersusChat where contentId = :id").setParameter("id", contentId).executeUpdate();
        em.createQuery("delete from VersusVote where contentId = :id").setParameter("id", contentId).executeUpdate();
        deleteAdmissions(contentId);
        deleteConfiguration(contentId);
    }

    private void deleteMatches(long contentId) {
        em.createQuery("delete from VersusMatch where contentId = :id").setParameter("id", contentId).executeUpdate();
    }

    private void deleteOptions(long contentId) {
        em.createQuery("delete from VersusOption where contentId = :id").setParameter("id", contentId).executeUpdate();
    }

    public boolean hasRetainedData(long contentId) {
        return em.createQuery("select 1 from VersusOption where contentId = :id", Integer.class)
                .setParameter("id", contentId).setMaxResults(1).getResultList().size() == 1;
    }

    public List<Long> dueGames(OffsetDateTime pauseCutoff, OffsetDateTime completeCutoff,
                               OffsetDateTime retentionCutoff) {
        var query = em.createQuery("select g.contentId from VersusGame g where " + DEADLINES + " order by g.contentId",
                Long.class);
        return query.setParameter("pauseCutoff", pauseCutoff).setParameter("completeCutoff", completeCutoff)
                .setParameter("retentionCutoff", retentionCutoff).getResultList();
    }

    public Long dueGame(String contentCode, OffsetDateTime now) {
        var query = em.createQuery("""
                select g.contentId from VersusGame g join Content c on c.id = g.contentId
                where c.code = :code and (
                """ + DEADLINES + ")", Long.class);
        return query.setParameter("code", contentCode).setParameter("pauseCutoff", now.minusHours(24))
                .setParameter("completeCutoff", now.minusDays(30)).setParameter("retentionCutoff", now.minusYears(2))
                .getSingleResultOrNull();
    }

    public String label(Long optionId) {
        return optionId == null ? null : em.find(VersusOption.class, optionId).getLabel();
    }

    public record RoundProgress(int ballots, int ballotNumber) {
    }

    public RoundProgress roundProgress(VersusMatch match) {
        Object[] row = em.createQuery("""
                select count(*), sum(case when m.slotNo <= :slot then 1 else 0 end)
                from VersusMatch m where m.contentId = :contentId and m.roundNo = :round and m.phase <> BYE
                """, Object[].class).setParameter("slot", match.getSlotNo())
                .setParameter("contentId", match.getContentId()).setParameter("round", match.getRoundNo())
                .getSingleResult();
        return new RoundProgress(((Number) row[0]).intValue(), row[1] == null ? 0 : ((Number) row[1]).intValue());
    }
}
