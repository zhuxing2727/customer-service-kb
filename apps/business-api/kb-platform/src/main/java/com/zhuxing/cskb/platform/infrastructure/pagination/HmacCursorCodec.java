package com.zhuxing.cskb.platform.infrastructure.pagination;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.common.pagination.CursorPosition;
import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;
import com.zhuxing.cskb.common.validation.InputLimits;
import com.zhuxing.cskb.platform.api.CursorCodec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacCursorCodec implements CursorCodec {
    private final byte[] key;
    private final Clock clock;
    private final long ttlSeconds;

    public HmacCursorCodec(byte[] key, Clock clock, Duration lifetime) {
        if (key.length < 32 || lifetime.toSeconds() < 60 || lifetime.toSeconds() > 3600)
            throw new IllegalArgumentException("INVALID_CURSOR_CONFIGURATION");
        this.key = key.clone();
        this.clock = clock;
        this.ttlSeconds = lifetime.toSeconds();
    }

    private byte[] sign(byte[] payload) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("CURSOR_SIGNING_FAILED");
        }
    }

    private String scope(CursorScope scope) {
        return scope.tenant().tenantId()
                + "|"
                + (scope.tenant().memberId() == null ? "-" : scope.tenant().memberId())
                + "|"
                + scope.queryFingerprint();
    }

    @Override
    public String encode(CursorScope scope, CursorWindow window) {
        validate(window);
        String body =
                "1|"
                        + scope(scope)
                        + "|"
                        + (clock.instant().getEpochSecond() + ttlSeconds)
                        + "|"
                        + window.after().createdAt().toEpochMilli()
                        + "|"
                        + window.after().id()
                        + "|"
                        + window.upperBound().createdAt().toEpochMilli()
                        + "|"
                        + window.upperBound().id();
        byte[] payload = body.getBytes(StandardCharsets.US_ASCII);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
                + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(payload));
    }

    @Override
    public CursorWindow decode(CursorScope scope, String token) {
        try {
            InputLimits.cursor(token);
            if (token == null || !token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{43}"))
                throw new IllegalArgumentException();
            String[] parts = token.split("\\.");
            byte[] payload = Base64.getUrlDecoder().decode(parts[0]);
            if (!MessageDigest.isEqual(sign(payload), Base64.getUrlDecoder().decode(parts[1])))
                throw new IllegalArgumentException();
            String[] fields = new String(payload, StandardCharsets.US_ASCII).split("\\|", -1);
            if (fields.length != 9
                    || !fields[0].equals("1")
                    || !(fields[1] + "|" + fields[2] + "|" + fields[3]).equals(scope(scope)))
                throw new IllegalArgumentException();
            long expires = Long.parseLong(fields[4]);
            long now = clock.instant().getEpochSecond();
            if (expires <= now || expires > now + ttlSeconds) throw new IllegalArgumentException();
            var result =
                    new CursorWindow(
                            new CursorPosition(
                                    Instant.ofEpochMilli(Long.parseLong(fields[5])),
                                    new ResourceId(fields[6])),
                            new CursorPosition(
                                    Instant.ofEpochMilli(Long.parseLong(fields[7])),
                                    new ResourceId(fields[8])));
            validate(result);
            return result;
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void validate(CursorWindow window) {
        int order = window.after().createdAt().compareTo(window.upperBound().createdAt());
        if (order > 0
                || (order == 0
                        && new BigInteger(window.after().id().value())
                                        .compareTo(new BigInteger(window.upperBound().id().value()))
                                > 0)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
