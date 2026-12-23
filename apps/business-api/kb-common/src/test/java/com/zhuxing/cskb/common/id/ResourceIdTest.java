package com.zhuxing.cskb.common.id;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ResourceIdTest {
    @Test
    void preservesUnsignedBigintMaximum() {
        assertEquals("18446744073709551615", new ResourceId("18446744073709551615").value());
    }

    @Test
    void rejectsNonCanonicalAndOverflowIds() {
        for (String value : new String[] {"0", "01", "-1", "1e3", "1.0", "18446744073709551616"}) {
            assertThrows(IllegalArgumentException.class, () -> new ResourceId(value));
        }
    }
}
