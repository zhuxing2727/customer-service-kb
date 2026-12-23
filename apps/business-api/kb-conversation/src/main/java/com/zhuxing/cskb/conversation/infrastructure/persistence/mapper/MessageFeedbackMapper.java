package com.zhuxing.cskb.conversation.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhuxing.cskb.conversation.infrastructure.persistence.entity.MessageFeedbackEntity;
import org.apache.ibatis.annotations.*;

public interface MessageFeedbackMapper extends BaseMapper<MessageFeedbackEntity> {
    @Select(
            "SELECT * FROM message_feedback WHERE tenant_id=#{tenant} AND message_id=#{message} AND"
                    + " member_id=#{member} FOR UPDATE")
    MessageFeedbackEntity lock(
            @Param("tenant") String tenant,
            @Param("message") String message,
            @Param("member") String member);

    @Insert(
            """
INSERT INTO message_feedback (id,message_id,member_id,rating,reason_code,comment,row_version)
VALUES (#{r.id},#{r.messageId},#{r.memberId},#{r.rating},#{r.reasonCode},#{r.comment},1)
""")
    int create(@Param("r") MessageFeedbackEntity row);

    @Update(
            """
UPDATE message_feedback SET rating=#{r.rating},reason_code=#{r.reasonCode},comment=#{r.comment},
    row_version=row_version+1,updated_at=UTC_TIMESTAMP(3)
WHERE tenant_id=#{r.tenantId} AND id=#{r.id} AND member_id=#{r.memberId} AND message_id=#{r.messageId}
""")
    int change(@Param("r") MessageFeedbackEntity row);
}
