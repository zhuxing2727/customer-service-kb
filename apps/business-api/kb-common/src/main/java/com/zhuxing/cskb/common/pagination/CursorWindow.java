package com.zhuxing.cskb.common.pagination;

import java.util.Objects;

public record CursorWindow(CursorPosition after, CursorPosition upperBound) {
    public CursorWindow {
        Objects.requireNonNull(after);
        Objects.requireNonNull(upperBound);
    }
}
