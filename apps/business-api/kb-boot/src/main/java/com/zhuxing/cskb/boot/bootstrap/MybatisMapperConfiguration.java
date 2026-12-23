package com.zhuxing.cskb.boot.bootstrap;

import javax.sql.DataSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnBean(DataSource.class)
@MapperScan(
        basePackages = {
            "com.zhuxing.cskb.identity.infrastructure.persistence.mapper",
            "com.zhuxing.cskb.knowledge.infrastructure.persistence.mapper",
            "com.zhuxing.cskb.governance.infrastructure.persistence.mapper",
            "com.zhuxing.cskb.platform.infrastructure.persistence.mapper",
            "com.zhuxing.cskb.ingestion.infrastructure.persistence.mapper",
            "com.zhuxing.cskb.conversation.infrastructure.persistence.mapper"
        })
public class MybatisMapperConfiguration {}
