package com.zhuxing.cskb.boot.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.zhuxing.cskb.common.id.ResourceId;
import com.zhuxing.cskb.identity.api.IdentityFacade;
import jakarta.servlet.DispatcherType;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;

class SessionGuardTest {
    @Test
    void asyncRedispatchRevalidatesTheCookieSessionAndClearsTheContext() throws Exception {
        var now = Instant.parse("2026-12-10T04:00:00Z");
        var identity = mock(IdentityFacade.class);
        var user = new IdentityFacade.User(new ResourceId("1101"), "tester", "测试", 1, false);
        when(identity.current(user.userId())).thenReturn(user);
        var guard =
                new SessionGuard(
                        identity,
                        Clock.fixed(now, ZoneOffset.UTC),
                        mock(SecurityErrors.class),
                        mock(DeviceDirectory.class));
        var request = new MockHttpServletRequest("POST", "/api/v1/chat/sessions/1/turns");
        request.setDispatcherType(DispatcherType.ASYNC);
        var session = request.getSession();
        session.setAttribute(SessionFields.USER, user.userId().value());
        session.setAttribute(SessionFields.VERSION, "1");
        session.setAttribute(SessionFields.BORN, Long.toString(now.toEpochMilli()));
        session.setAttribute(SessionFields.DEVICE, "fixture-device");
        SecurityContextHolder.clearContext();

        guard.doFilter(
                request,
                new MockHttpServletResponse(),
                (req, res) -> {
                    var authentication = SecurityContextHolder.getContext().getAuthentication();
                    assertNotNull(authentication);
                    assertTrue(authentication.isAuthenticated());
                    assertEquals(user, authentication.getPrincipal());
                });

        verify(identity).current(user.userId());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
