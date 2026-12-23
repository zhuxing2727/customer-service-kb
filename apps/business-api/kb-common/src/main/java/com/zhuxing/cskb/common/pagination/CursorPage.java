package com.zhuxing.cskb.common.pagination;

import com.zhuxing.cskb.common.validation.InputLimits;
import java.util.List;

public record CursorPage<T>(List<T> items, String nextCursor) {
    public CursorPage {
        items = List.copyOf(items);
        if (items.size() > 100) throw new IllegalArgumentException("PAGE_TOO_LARGE");
        InputLimits.cursor(nextCursor);
    }
}
