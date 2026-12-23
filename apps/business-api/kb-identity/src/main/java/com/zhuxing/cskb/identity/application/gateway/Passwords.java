package com.zhuxing.cskb.identity.application.gateway;

public interface Passwords {
    String hash(String value);

    boolean matches(String value, String hash);
}
