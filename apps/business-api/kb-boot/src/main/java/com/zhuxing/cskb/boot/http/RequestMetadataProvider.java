package com.zhuxing.cskb.boot.http;

/** Supplies transport metadata without exposing request context storage to controllers. */
public interface RequestMetadataProvider {
    String requestId();
}
