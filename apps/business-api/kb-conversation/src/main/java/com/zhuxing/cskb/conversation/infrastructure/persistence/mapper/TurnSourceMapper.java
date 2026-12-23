package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.TurnSourceEntity;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface TurnSourceMapper extends BaseMapper<TurnSourceEntity> {
    @Insert(
            """
INSERT INTO turn_sources (id,turn_id,kb_id,document_id,version_id,manifest_id,
    chunk_id,index_build_id,generation,content_sha256,authz_epoch,source_state,checked_at)
VALUES (#{r.id},#{r.turnId},#{r.kbId},#{r.documentId},#{r.versionId},
    #{r.manifestId},#{r.chunkId},#{r.indexBuildId},#{r.generation},#{r.contentSha256},
    #{r.authzEpoch},'AVAILABLE',#{r.checkedAt})
""")
    int create(@Param("r") TurnSourceEntity row);

    @Select("SELECT * FROM turn_sources WHERE tenant_id=#{tenant} AND turn_id=#{turn} ORDER BY id")
    List<TurnSourceEntity> list(@Param("tenant") String tenant, @Param("turn") String turn);
}
