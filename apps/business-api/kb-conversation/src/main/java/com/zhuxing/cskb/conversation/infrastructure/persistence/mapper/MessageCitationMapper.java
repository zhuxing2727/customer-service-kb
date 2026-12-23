package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.MessageCitationEntity;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface MessageCitationMapper extends BaseMapper<MessageCitationEntity> {
    @Insert(
            """
INSERT INTO message_citations (id,message_id,citation_no,document_id,
    version_id,manifest_id,chunk_id,document_title_snapshot,location_snapshot_json,
    excerpt_snapshot,source_content_sha256,status,row_version)
VALUES (#{r.id},#{r.messageId},#{r.citationNo},#{r.documentId},
    #{r.versionId},#{r.manifestId},#{r.chunkId},#{r.documentTitleSnapshot},
    #{r.locationSnapshotJson},#{r.excerptSnapshot},#{r.sourceContentSha256},'AVAILABLE',1)
""")
    int create(@Param("r") MessageCitationEntity row);

    @Select(
            "SELECT * FROM message_citations WHERE tenant_id=#{tenant} AND message_id=#{message}"
                    + " ORDER BY citation_no")
    List<MessageCitationEntity> list(
            @Param("tenant") String tenant, @Param("message") String message);
}
