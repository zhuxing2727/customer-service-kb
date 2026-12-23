package com.zhuxing.cskb.boot.security;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import java.time.*;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.*;

public final class DeviceDirectory {
    public record Device(
            ResourceId sessionId,
            String deviceSummary,
            Instant lastActiveAt,
            Instant expiresAt,
            boolean current) {}

    private final StringRedisTemplate redis;
    private final SessionRepository<? extends Session> sessions;
    private final AuthSettings settings;
    private final Clock clock;

    public DeviceDirectory(
            StringRedisTemplate redis,
            SessionRepository<? extends Session> sessions,
            AuthSettings settings,
            Clock clock) {
        this.redis = redis;
        this.sessions = sessions;
        this.settings = settings;
        this.clock = clock;
    }

    private String index(String uid) {
        return settings.namespace + ":devices:" + uid;
    }

    private String mapping(String uid, String device) {
        return index(uid) + ":" + device;
    }

    public void register(String uid, String device, String sid) {
        if (list(uid, sid).size() >= 100) throw new BusinessException(ErrorCode.RATE_LIMITED);
        redis.opsForValue().set(mapping(uid, device), sid, Duration.ofHours(8));
        redis.opsForZSet().add(index(uid), device, clock.millis());
        redis.expire(index(uid), Duration.ofHours(8));
    }

    public boolean revoked(String uid, String device) {
        return Boolean.TRUE.equals(redis.hasKey(mapping(uid, device) + ":revoked"));
    }

    public List<Device> list(String uid, String currentSid) {
        var ids = redis.opsForZSet().reverseRange(index(uid), 0, 99);
        var result = new ArrayList<Device>();
        if (ids == null) return List.of();
        for (String device : ids) {
            String sid = redis.opsForValue().get(mapping(uid, device));
            Session session = sid == null ? null : sessions.findById(sid);
            if (session == null
                    || !uid.equals(session.getAttribute(SessionFields.USER))
                    || revoked(uid, device)) {
                forget(uid, device);
                continue;
            }
            Instant absolute =
                    Instant.ofEpochMilli(Long.parseLong(session.getAttribute(SessionFields.BORN)));
            Instant expires = session.getLastAccessedTime().plus(Duration.ofMinutes(30));
            absolute = absolute.plus(Duration.ofHours(8));
            if (absolute.isBefore(expires)) expires = absolute;
            if (!expires.isAfter(clock.instant())) {
                sessions.deleteById(sid);
                forget(uid, device);
                continue;
            }
            result.add(
                    new Device(
                            new ResourceId(device),
                            session.getAttribute(SessionFields.SUMMARY),
                            session.getLastAccessedTime(),
                            expires,
                            sid.equals(currentSid)));
        }
        return List.copyOf(result);
    }

    public void revoke(String uid, ResourceId device) {
        String sid = redis.opsForValue().get(mapping(uid, device.value()));
        Session session = sid == null ? null : sessions.findById(sid);
        if (session == null || !uid.equals(session.getAttribute(SessionFields.USER)))
            throw new BusinessException(ErrorCode.RESOURCE_UNAVAILABLE);
        redis.opsForValue()
                .set(mapping(uid, device.value()) + ":revoked", "1", Duration.ofHours(8));
        sessions.deleteById(sid);
        forget(uid, device.value());
    }

    public void forget(String uid, String device) {
        redis.delete(mapping(uid, device));
        redis.opsForZSet().remove(index(uid), device);
    }

    public void revokeAll(String uid) {
        for (var device : list(uid, "")) revoke(uid, device.sessionId());
    }
}
