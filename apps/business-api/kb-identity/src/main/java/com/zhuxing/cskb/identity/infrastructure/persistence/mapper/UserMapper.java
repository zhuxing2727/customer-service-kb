package com.zhuxing.cskb.identity.infrastructure.persistence.mapper;

import org.apache.ibatis.annotations.Param;

public interface UserMapper {
    AccountRow lockByLogin(@Param("login") String login);

    AccountRow lockById(@Param("userId") String userId);

    int insertAccount(
            @Param("userId") String userId,
            @Param("login") String login,
            @Param("passwordHash") String passwordHash);

    int incrementVersion(@Param("userId") String userId);

    int setAcceptedPassword(
            @Param("userId") String userId, @Param("passwordHash") String passwordHash);

    record AccountRow(
            String id,
            String loginName,
            String displayName,
            String passwordHash,
            String status,
            long authVersion,
            boolean passwordChangeRequired) {
        @Override
        public String toString() {
            return "AccountRow[credentials=REDACTED]";
        }
    }
}
