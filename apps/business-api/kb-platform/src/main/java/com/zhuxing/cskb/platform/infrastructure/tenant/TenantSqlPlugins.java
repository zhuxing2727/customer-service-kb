package com.zhuxing.cskb.platform.infrastructure.tenant;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;

public final class TenantSqlPlugins {
    private TenantSqlPlugins() {}

    public static MybatisPlusInterceptor create() {
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantSqlInterceptor());
        var pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(100L);
        plugin.addInnerInterceptor(pagination);
        return plugin;
    }
}
