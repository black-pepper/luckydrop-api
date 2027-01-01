package com.luckydrop.api.domain.versus.repository;

import com.luckydrop.api.domain.versus.entity.*;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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

    public boolean hasEnoughCandidates(long contentId) {
        return em.createQuery("select 1 from VersusOption where contentId = :id", Integer.class)
                .setParameter("id", contentId).setMaxResults(2).getResultList().size() == 2;
    }

    public boolean hasQuestions(long contentId) {
        return !em.createQuery("select 1 from VersusMatch where contentId = :id and question is not null", Integer.class)
                .setParameter("id", contentId).setMaxResults(1).getResultList().isEmpty();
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

    public VersusMatchOption.Sides sides(VersusMatch match) {
        if (match == null) {
            return new VersusMatchOption.Sides(null, null);
        }
        return VersusMatchOption.Sides.from(em.createQuery("from VersusMatchOption where matchId = :id",
                VersusMatchOption.class).setParameter("id", match.getId()).getResultList());
    }

    public Map<Long, List<VersusMatchOption>> assignments(long contentId) {
        return em.createQuery("from VersusMatchOption where contentId = :id", VersusMatchOption.class)
                .setParameter("id", contentId).getResultList().stream()
                .collect(Collectors.groupingBy(VersusMatchOption::getMatchId));
    }

    public record Counts(long a, long b) {
    }

    public Counts counts(long matchId) {
        var rows = em.createQuery("""
                select a.ordinal, count(v.invitationId)
                from VersusMatchOption a left join VersusVote v
                  on v.matchId = a.matchId and v.optionId = a.optionId
                where a.matchId = :id group by a.ordinal order by a.ordinal
                """, Object[].class).setParameter("id", matchId).getResultList();
        return new Counts((Long) rows.get(0)[1], (Long) rows.get(1)[1]);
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
                and exists (select 1 from VersusAdmission a where a.contentId = :contentId and a.invitationId = i.id)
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

    public List<VersusChat> visibleChats(long matchId, Long optionId, Long before, int limit) {
        String cursor = before == null ? "" : " and id < :before";
        var query = em.createQuery("""
                from VersusChat where matchId = :id and optionId = :optionId and hiddenAt is null
                """ + cursor + " order by id desc", VersusChat.class)
                .setParameter("id", matchId).setParameter("optionId", optionId).setMaxResults(limit);
        if (before != null) {
            query.setParameter("before", before);
        }
        return query.getResultList();
    }

    public List<VersusChat> participantChats(long matchId, Long optionId, VersusChat anchor, int limit) {
        String side = optionId == null ? "" : " and optionId = :optionId";
        String cursor = anchor == null ? "" : " and (createdAt < :at or (createdAt = :at and id < :before))";
        var query = em.createQuery("from VersusChat where matchId = :id and hiddenAt is null"
                        + side + cursor + " order by createdAt desc, id desc", VersusChat.class)
                .setParameter("id", matchId).setMaxResults(limit);
        if (optionId != null) {
            query.setParameter("optionId", optionId);
        }
        if (anchor != null) {
            query.setParameter("at", anchor.getCreatedAt()).setParameter("before", anchor.getId());
        }
        return query.getResultList();
    }

    public long visibleChatCount(long matchId) {
        return em.createQuery("select count(*) from VersusChat where matchId = :id and hiddenAt is null", Long.class)
                .setParameter("id", matchId).getSingleResult();
    }

    public List<VersusChat> moderationChats(long matchId, int limit) {
        return em.createQuery("""
                from VersusChat where matchId = :id and hiddenAt is null order by id desc
                """, VersusChat.class).setParameter("id", matchId).setMaxResults(limit).getResultList();
    }

    public record Nickname(Side side, String name) {
    }

    public List<Nickname> liveNicknames(long matchId) {
        // Approved selections survive access revocation. Use the current display name even for soft-deleted codes.
        List<?> rows = em.createNativeQuery("""
                select a.ordinal, i.name from versus_votes v
                join versus_match_options a on a.match_id = v.match_id and a.option_id = v.option_id
                join invitation_codes i on i.id = v.invitation_id
                where v.match_id = :id order by i.name, i.id
                """, Object[].class).setParameter("id", matchId).getResultList();
        return rows.stream().map(Object[].class::cast)
                .map(row -> new Nickname(((Number) row[0]).intValue() == 0 ? Side.A : Side.B, (String) row[1])).toList();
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
        em.createQuery("delete from VersusMatchOption where contentId = :id").setParameter("id", contentId).executeUpdate();
        deleteMatches(contentId);
        deleteOptions(contentId);
    }

    public void deleteAdmissions(long contentId) {
        em.createQuery("delete from VersusAdmission where contentId = :id").setParameter("id", contentId).executeUpdate();
    }

    public void purge(long contentId) {
        em.createQuery("update VersusMatch set winnerId = null where contentId = :id and winnerId is not null")
                .setParameter("id", contentId).executeUpdate();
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

    public Long dueGame(String contentCode, OffsetDateTime pauseCutoff, OffsetDateTime completeCutoff,
                        OffsetDateTime retentionCutoff) {
        var query = em.createQuery("""
                select g.contentId from VersusGame g join Content c on c.id = g.contentId
                where c.code = :code and (
                """ + DEADLINES + ")", Long.class);
        return query.setParameter("code", contentCode).setParameter("pauseCutoff", pauseCutoff)
                .setParameter("completeCutoff", completeCutoff).setParameter("retentionCutoff", retentionCutoff)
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
