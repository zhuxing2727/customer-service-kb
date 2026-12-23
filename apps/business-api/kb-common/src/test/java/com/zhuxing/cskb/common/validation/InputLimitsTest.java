package com.zhuxing.cskb.common.validation;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.id.ResourceId;
import org.junit.jupiter.api.Test;

class InputLimitsTest {
    @Test
    void unicodeLimitsCountCodePointsAndRejectBrokenSurrogates() {
        String question = "😀".repeat(2000);
        assertEquals(question, InputLimits.question(question));
        assertThrows(BusinessException.class, () -> InputLimits.question(question + "😀"));
        assertThrows(BusinessException.class, () -> InputLimits.question("\uD800"));
        assertThrows(BusinessException.class, () -> InputLimits.question("  "));
    }

    @Test
    void pageAndIdentifierBoundsAreEnforced() {
        assertEquals(20, InputLimits.pageSize(null));
        assertEquals(100, InputLimits.pageSize(100));
        assertThrows(BusinessException.class, () -> InputLimits.pageSize(101));
        assertThrows(BusinessException.class, () -> InputLimits.pageSize(0));
        assertThrows(BusinessException.class, () -> InputLimits.keyword("中".repeat(101)));
        assertEquals(1, InputLimits.ids(java.util.List.of(new ResourceId("1")), 5).size());
    }
}
