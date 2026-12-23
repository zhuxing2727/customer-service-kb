package com.zhuxing.cskb.conversation.api;

public final class StreamClosedException extends RuntimeException {
    public StreamClosedException() {
        super("CLIENT_STREAM_CLOSED");
    }
}
