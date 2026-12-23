package com.zhuxing.cskb.boot.security;

import jakarta.servlet.http.*;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.security.web.csrf.*;

/** Session values stay simple JSON strings, without Java object deserialization. */
public final class StringSessionCsrfRepository implements CsrfTokenRepository {
    public CsrfToken generateToken(HttpServletRequest request) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return token(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    private CsrfToken token(String value) {
        return new DefaultCsrfToken("X-CSRF-Token", "_csrf", value);
    }

    public void saveToken(
            CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(token != null);
        if (session != null) {
            if (token == null) session.removeAttribute(SessionFields.CSRF);
            else session.setAttribute(SessionFields.CSRF, token.getToken());
        }
    }

    public CsrfToken loadToken(HttpServletRequest request) {
        var session = request.getSession(false);
        Object value = session == null ? null : session.getAttribute(SessionFields.CSRF);
        return value instanceof String text ? token(text) : null;
    }
}
