package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.ChatMessageEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface ChatMessageMapper extends BaseMapper<ChatMessageEntity> {
    @Select("SELECT * FROM chat_messages WHERE tenant_id=#{tenant} AND id=#{id}")
    ChatMessageEntity find(@Param("tenant") String tenant, @Param("id") String id);

    @Select(
            "SELECT * FROM chat_messages WHERE tenant_id=#{tenant} AND turn_id=#{turn} AND"
                    + " role='ASSISTANT'")
    ChatMessageEntity assistant(@Param("tenant") String tenant, @Param("turn") String turn);

    @Select(
            "SELECT * FROM chat_messages WHERE tenant_id=#{tenant} AND turn_id=#{turn} ORDER BY"
                    + " sequence_no")
    List<ChatMessageEntity> turn(@Param("tenant") String tenant, @Param("turn") String turn);

    @Select(
            """
            SELECT * FROM chat_messages WHERE tenant_id=#{tenant} AND session_id=#{session}
              AND (created_at > #{afterTime} OR (created_at=#{afterTime} AND id > #{afterId}))
              AND (created_at < #{upperTime} OR (created_at=#{upperTime} AND id <= #{upperId}))
            ORDER BY created_at,id LIMIT #{limit}
            """)
    List<ChatMessageEntity> page(
            @Param("tenant") String tenant,
            @Param("session") String session,
            @Param("afterTime") Instant afterTime,
            @Param("afterId") String afterId,
            @Param("upperTime") Instant upperTime,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    @Insert(
            """
            INSERT INTO chat_messages (id,session_id,turn_id,role,sequence_no,content,
                content_status,content_sha256,created_at,row_version)
            VALUES (#{r.id},#{r.sessionId},#{r.turnId},#{r.role},#{r.sequenceNo},
                #{r.content},#{r.contentStatus},#{r.contentSha256},#{r.createdAt},1)
            """)
    int create(@Param("r") ChatMessageEntity row);

    @Update(
            """
UPDATE chat_messages SET content=#{text},content_sha256=#{hash},content_status=#{status},
    row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND turn_id=#{turn} AND role='ASSISTANT'
  AND EXISTS (SELECT 1 FROM chat_turns t WHERE t.tenant_id=#{tenant} AND t.id=#{turn}
    AND t.status IN ('CREATED','RETRIEVING','GENERATING','CANCELLED'))
""")
    int checkpoint(
            @Param("tenant") String tenant,
            @Param("turn") String turn,
            @Param("text") String text,
            @Param("hash") String hash,
            @Param("status") String status);
}
