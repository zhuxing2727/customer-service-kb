package com.zhuxing.cskb.platform.api;

import com.zhuxing.cskb.common.pagination.CursorScope;
import com.zhuxing.cskb.common.pagination.CursorWindow;

public interface CursorCodec {
    String encode(CursorScope scope, CursorWindow window);

    CursorWindow decode(CursorScope scope, String token);
}
