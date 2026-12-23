package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.ChatSessionEntity;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface ChatSessionMapper extends BaseMapper<ChatSessionEntity> {
    @Select("SELECT * FROM chat_sessions WHERE tenant_id=#{tenant} AND id=#{id}")
    ChatSessionEntity control(@Param("tenant") String tenant, @Param("id") String id);

    @Select("SELECT * FROM chat_sessions WHERE tenant_id=#{tenant} AND id=#{id} FOR UPDATE")
    ChatSessionEntity controlLock(@Param("tenant") String tenant, @Param("id") String id);

    @Select(
            """
            SELECT * FROM chat_sessions WHERE tenant_id=#{tenant} AND owner_member_id=#{member}
              AND id=#{id} AND status IN ('ACTIVE','ARCHIVED')
            """)
    ChatSessionEntity find(
            @Param("tenant") String tenant, @Param("member") String member, @Param("id") String id);

    @Select(
            """
            SELECT * FROM chat_sessions WHERE tenant_id=#{tenant} AND owner_member_id=#{member}
              AND id=#{id} AND status IN ('ACTIVE','ARCHIVED') FOR UPDATE
            """)
    ChatSessionEntity lock(
            @Param("tenant") String tenant, @Param("member") String member, @Param("id") String id);

    @Select(
            """
            SELECT * FROM chat_sessions WHERE tenant_id=#{tenant} AND owner_member_id=#{member}
              AND status IN ('ACTIVE','ARCHIVED')
              AND (created_at > #{afterTime} OR (created_at=#{afterTime} AND id > #{afterId}))
              AND (created_at < #{upperTime} OR (created_at=#{upperTime} AND id <= #{upperId}))
            ORDER BY created_at,id LIMIT #{limit}
            """)
    List<ChatSessionEntity> page(
            @Param("tenant") String tenant,
            @Param("member") String member,
            @Param("afterTime") Instant afterTime,
            @Param("afterId") String afterId,
            @Param("upperTime") Instant upperTime,
            @Param("upperId") String upperId,
            @Param("limit") int limit);

    @Insert(
            """
INSERT INTO chat_sessions (id,owner_member_id,title,kb_scope_json,status,
    last_sequence_no,row_version,last_active_at,created_at,created_by,updated_by)
VALUES (#{row.id},#{row.ownerMemberId},#{row.title},
    #{row.kbScopeJson},'ACTIVE',0,1,#{row.createdAt},#{row.createdAt},#{row.ownerMemberId},#{row.ownerMemberId})
""")
    int create(@Param("row") ChatSessionEntity row);

    @Update(
            """
UPDATE chat_sessions SET title=#{title},row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND id=#{id} AND row_version=#{version} AND status='ACTIVE'
""")
    int rename(
            @Param("tenant") String tenant,
            @Param("id") String id,
            @Param("title") String title,
            @Param("version") long version);

    @Update(
            """
UPDATE chat_sessions SET active_turn_id=#{turn},last_sequence_no=#{sequence},
    row_version=row_version+1,last_active_at=UTC_TIMESTAMP(3),updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND id=#{id} AND active_turn_id IS NULL AND status='ACTIVE'
""")
    int claim(
            @Param("tenant") String tenant,
            @Param("id") String id,
            @Param("turn") String turn,
            @Param("sequence") long sequence);

    @Update(
            """
UPDATE chat_sessions SET active_turn_id=NULL,row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND id=#{id} AND active_turn_id=#{turn}
""")
    int release(@Param("tenant") String tenant, @Param("id") String id, @Param("turn") String turn);

    @Update(
            """
UPDATE chat_sessions SET status='DELETING',row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{tenant} AND id=#{id} AND status IN ('ACTIVE','ARCHIVED')
""")
    int deleting(@Param("tenant") String tenant, @Param("id") String id);
}
