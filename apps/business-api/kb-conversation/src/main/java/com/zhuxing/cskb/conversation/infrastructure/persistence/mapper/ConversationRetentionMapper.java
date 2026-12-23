package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.ChatTurnEntity;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface ConversationRetentionMapper {
    @Select(
            """
            <script>
            SELECT t.* FROM chat_turns t WHERE t.tenant_id=#{tenant}
              <if test="after != null">AND t.id &gt; #{after}</if>
              AND
              <choose>
                <when test="kind == 'CHAT'"> t.session_id=#{resource} </when>
                <otherwise> EXISTS (SELECT 1 FROM turn_sources s WHERE s.tenant_id=#{tenant}
                    AND s.turn_id=t.id
                    <choose>
                      <when test="kind == 'DOCUMENT'"> AND s.document_id=#{resource} </when>
                      <otherwise> AND s.kb_id=#{resource} </otherwise>
                    </choose>)
                </otherwise>
              </choose>
            ORDER BY t.id LIMIT #{limit}
            </script>
            """)
    List<ChatTurnEntity> affected(
            @Param("tenant") String tenant,
            @Param("kind") String kind,
            @Param("resource") String resource,
            @Param("after") String after,
            @Param("limit") int limit);

    @Update(
            """
            UPDATE chat_turns SET source_visibility_status=#{visibility},row_version=row_version+1,
                updated_at=UTC_TIMESTAMP(3)
            WHERE tenant_id=#{tenant} AND id=#{turn}
            """)
    int restrict(
            @Param("tenant") String tenant,
            @Param("turn") String turn,
            @Param("visibility") String visibility);

    @Update(
            """
            UPDATE turn_sources SET source_state=#{state},checked_at=UTC_TIMESTAMP(3)
            WHERE tenant_id=#{tenant} AND turn_id=#{turn}
            """)
    int restrictSources(
            @Param("tenant") String tenant,
            @Param("turn") String turn,
            @Param("state") String state);

    @Update(
            """
UPDATE chat_messages SET content='',content_sha256=SHA2('',256),content_status='REDACTED',
    sanitized_at=UTC_TIMESTAMP(3),row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND turn_id=#{turn} AND (role='ASSISTANT' OR #{includeUser})
""")
    int redactMessages(
            @Param("tenant") String tenant,
            @Param("turn") String turn,
            @Param("includeUser") boolean includeUser);

    @Update(
            """
UPDATE message_citations SET document_title_snapshot='',excerpt_snapshot=NULL,
    location_snapshot_json=JSON_OBJECT('schemaVersion',1),answer_span_json=NULL,
    status='DELETED',row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND message_id IN
    (SELECT m.id FROM chat_messages m WHERE m.tenant_id=#{tenant} AND m.turn_id=#{turn})
""")
    int redactCitations(@Param("tenant") String tenant, @Param("turn") String turn);

    @Update(
            """
UPDATE message_feedback SET comment=NULL,reason_code=NULL,row_version=row_version+1,
    updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND message_id IN
    (SELECT m.id FROM chat_messages m WHERE m.tenant_id=#{tenant} AND m.turn_id=#{turn})
""")
    int redactFeedback(@Param("tenant") String tenant, @Param("turn") String turn);

    @Update(
            """
UPDATE chat_sessions SET status='DELETING',row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND id=#{session} AND status != 'DELETED'
""")
    int block(@Param("tenant") String tenant, @Param("session") String session);

    @Update(
            """
            UPDATE chat_sessions SET status='DELETED',title='',deleted_at=UTC_TIMESTAMP(3),
                row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
            WHERE tenant_id=#{tenant} AND id=#{session}
            """)
    int tombstone(@Param("tenant") String tenant, @Param("session") String session);

    @Select(
            """
SELECT
  (SELECT COUNT(*) FROM chat_turns WHERE tenant_id=#{tenant} AND id=#{turn}
    AND (status IN ('CREATED','RETRIEVING','GENERATING') OR source_visibility_status='NORMAL'))
+ (SELECT COUNT(*) FROM turn_sources WHERE tenant_id=#{tenant} AND turn_id=#{turn} AND source_state='AVAILABLE')
+ (SELECT COUNT(*) FROM chat_messages WHERE tenant_id=#{tenant} AND turn_id=#{turn}
    AND (role='ASSISTANT' OR #{includeUser}) AND (content != '' OR content_status != 'REDACTED'))
+ (SELECT COUNT(*) FROM message_citations c WHERE c.tenant_id=#{tenant}
    AND c.message_id IN (SELECT m.id FROM chat_messages m WHERE m.tenant_id=#{tenant} AND m.turn_id=#{turn})
    AND (c.excerpt_snapshot IS NOT NULL OR c.document_title_snapshot != '' OR c.answer_span_json IS NOT NULL
        OR JSON_LENGTH(c.location_snapshot_json) != 1 OR c.status != 'DELETED'))
+ (SELECT COUNT(*) FROM message_feedback f WHERE f.tenant_id=#{tenant}
    AND f.message_id IN (SELECT m.id FROM chat_messages m WHERE m.tenant_id=#{tenant} AND m.turn_id=#{turn})
    AND (f.comment IS NOT NULL OR f.reason_code IS NOT NULL))
""")
    int remaining(
            @Param("tenant") String tenant,
            @Param("turn") String turn,
            @Param("includeUser") boolean includeUser);

    @Select(
            "SELECT COUNT(*) FROM chat_sessions WHERE tenant_id=#{tenant} AND id=#{session} AND"
                    + " (status != 'DELETED' OR title != '')")
    int remainingSession(@Param("tenant") String tenant, @Param("session") String session);
}
