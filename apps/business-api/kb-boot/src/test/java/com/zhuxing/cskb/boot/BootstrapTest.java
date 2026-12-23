package com.zhuxing.cskb.boot;

import static org.junit.jupiter.api.Assertions.*;

import com.zhuxing.cskb.boot.bootstrap.RuntimeConfiguration;
import com.zhuxing.cskb.common.id.IdGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "ID_NODE_LOCK_DIR=target/test-node-leases/bootstrap")
class BootstrapTest {
    @Autowired IdGenerator ids;

    @Test
    void createsConfiguredIdPortWithoutStartingAWebServer() {
        assertNotNull(ids.next());
    }

    @Test
    void productionMustDeclareItsOwnNodeId() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withUserConfiguration(RuntimeConfiguration.class)
                .withPropertyValues("APP_ENV=production")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }
}
