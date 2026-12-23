package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.ChatTurnEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface ChatTurnMapper extends BaseMapper<ChatTurnEntity> {
    @Update(
            """
UPDATE chat_turns SET evidence_snapshot_json=JSON_SET(COALESCE(evidence_snapshot_json,
    JSON_OBJECT('schemaVersion',1)),'$.execution',CAST(#{state} AS JSON)),row_version=row_version+1
WHERE tenant_id=#{tenant} AND id=#{id} AND status='CREATED'
""")
    int execution(
            @Param("tenant") String tenant, @Param("id") String id, @Param("state") String state);

    @Select("SELECT * FROM chat_turns WHERE tenant_id=#{tenant} AND id=#{id}")
    ChatTurnEntity find(@Param("tenant") String tenant, @Param("id") String id);

    @Select("SELECT * FROM chat_turns WHERE tenant_id=#{tenant} AND id=#{id} FOR UPDATE")
    ChatTurnEntity lock(@Param("tenant") String tenant, @Param("id") String id);

    @Select(
            """
            SELECT * FROM chat_turns WHERE tenant_id=#{tenant} AND session_id=#{session}
              AND idempotency_key=#{key}
            """)
    ChatTurnEntity byKey(
            @Param("tenant") String tenant,
            @Param("session") String session,
            @Param("key") String key);

    @Select(
            "SELECT COALESCE(MAX(turn_no),0)+1 FROM chat_turns WHERE tenant_id=#{tenant} AND"
                    + " session_id=#{session}")
    int nextNo(@Param("tenant") String tenant, @Param("session") String session);

    @Insert(
            """
INSERT INTO chat_turns (id,session_id,requested_by,turn_no,idempotency_key,
    request_hash,status,retrieval_generation,authz_epoch_snapshot,started_at,created_at,
    updated_at,model_profile_id,prompt_version,currency,reserved_cost,trace_id,
    source_visibility_status,row_version,retry_of_turn_id,created_by,updated_by)
VALUES (#{r.id},#{r.sessionId},#{r.requestedBy},#{r.turnNo},#{r.idempotencyKey},
    #{r.requestHash},'CREATED',#{r.retrievalGeneration},#{r.authzEpochSnapshot},#{r.startedAt},
    #{r.startedAt},#{r.startedAt},#{r.modelProfileId},#{r.promptVersion},#{r.currency},
    #{r.reservedCost},#{r.traceId},'NORMAL',1,#{r.retryOfTurnId},#{r.requestedBy},#{r.requestedBy})
""")
    int create(@Param("r") ChatTurnEntity row);

    @Update(
            """
UPDATE chat_turns SET status=#{status},failure_code=#{failure},row_version=row_version+1,
    terminal_event_summary_json=#{summary},updated_at=#{now},
    completed_at=CASE WHEN #{terminal} THEN #{now} ELSE completed_at END
WHERE tenant_id=#{tenant} AND id=#{id} AND status=#{expected}
""")
    int transition(
            @Param("tenant") String tenant,
            @Param("id") String id,
            @Param("expected") String expected,
            @Param("status") String status,
            @Param("failure") String failure,
            @Param("summary") String summary,
            @Param("terminal") boolean terminal,
            @Param("now") Instant now);

    @Update(
            """
UPDATE chat_turns SET evidence_snapshot_json=JSON_MERGE_PATCH(evidence_snapshot_json,CAST(#{snapshot} AS JSON)),updated_at=UTC_TIMESTAMP(3),
    row_version=row_version+1 WHERE tenant_id=#{tenant} AND id=#{id} AND status='RETRIEVING'
""")
    int evidence(
            @Param("tenant") String tenant,
            @Param("id") String id,
            @Param("snapshot") String snapshot);

    @Select(
            """
            SELECT * FROM chat_turns WHERE tenant_id=#{tenant} AND session_id=#{session}
              AND id < #{before} AND status='COMPLETED' AND source_visibility_status='NORMAL'
            ORDER BY turn_no DESC LIMIT 3
            """)
    List<ChatTurnEntity> history(
            @Param("tenant") String tenant,
            @Param("session") String session,
            @Param("before") String before);

    @Select(
            """
SELECT * FROM chat_turns WHERE tenant_id=#{tenant} AND started_at <= #{cutoff}
  AND status IN ('CREATED','RETRIEVING','GENERATING') ORDER BY started_at,id LIMIT #{limit}
""")
    List<ChatTurnEntity> expired(
            @Param("tenant") String tenant,
            @Param("cutoff") Instant cutoff,
            @Param("limit") int limit);
}
