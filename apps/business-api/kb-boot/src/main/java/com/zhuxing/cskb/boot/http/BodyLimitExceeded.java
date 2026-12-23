package com.zhuxing.cskb.boot.http;

final class BodyLimitExceeded extends RuntimeException {
    BodyLimitExceeded() {
        super("REQUEST_TOO_LARGE");
    }
}
