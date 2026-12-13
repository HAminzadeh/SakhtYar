package com.sakhtyar.agents.memory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcConversationMemoryStore implements MemoryStore {
    private final JdbcTemplate jdbc;
    JdbcConversationMemoryStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public Optional<Policy> find(String actor, UUID conversationId) {
        return jdbc.query("""
            select id, case_id, created_by, memory_revision, memory_enabled_since, memory_retention_days
            from agent_conversation where id = ? and created_by = ?
            """, (rs, n) -> {
            Timestamp since = rs.getTimestamp("memory_enabled_since");
            return new Policy(new MemoryScope(rs.getString("created_by"),
                    rs.getObject("case_id", UUID.class), rs.getObject("id", UUID.class)),
                    rs.getLong("memory_revision"), since == null ? null : since.toInstant(),
                    rs.getObject("memory_retention_days", Integer.class));
        }, conversationId, actor).stream().findFirst();
    }

    @Override public boolean compareAndSet(Policy previous, Instant enabledSince, Integer retentionDays) {
        var key = previous.scope();
        return jdbc.update("""
            update agent_conversation
            set memory_revision = memory_revision + 1, memory_enabled_since = ?, memory_retention_days = ?
            where id = ? and created_by = ? and case_id is not distinct from cast(? as uuid)
              and memory_revision = ?
            """, enabledSince == null ? null : Timestamp.from(enabledSince), retentionDays,
                key.conversationId(), key.actor(), key.caseId(), previous.revision()) == 1;
    }

    @Override public List<MemoryWindow.Entry> recent(Policy policy, Instant cutoff, Instant asOf) {
        var key = policy.scope();
        return jdbc.query("""
            select m.id, m.role, m.created_at,
                   case when octet_length(m.content) <= ? then m.content else null end as bounded_content
            from agent_message m join agent_conversation c on c.id = m.conversation_id
            where c.id = ? and c.created_by = ? and c.case_id is not distinct from cast(? as uuid)
              and c.memory_revision = ? and c.memory_enabled_since is not null
              and m.created_at >= ? and m.created_at <= ?
            order by m.created_at desc, m.id desc limit ?
            """, (rs, n) -> new MemoryWindow.Entry(rs.getObject("id", UUID.class),
                rs.getString("role"), rs.getString("bounded_content"), rs.getTimestamp("created_at").toInstant()),
                MemoryWindow.MAX_BYTES, key.conversationId(), key.actor(), key.caseId(), policy.revision(),
                Timestamp.from(cutoff), Timestamp.from(asOf), MemoryWindow.MAX_MESSAGES + 1);
    }
}
