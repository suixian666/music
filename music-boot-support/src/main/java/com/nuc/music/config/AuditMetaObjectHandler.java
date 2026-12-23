package com.nuc.music.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.nuc.music.common.util.DateUtils;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

/**
 * 审计字段自动填充。
 *
 * <p>统一维护租户、创建/更新人、创建/更新时间、逻辑删除与乐观锁初始值，
 * 业务代码不需要重复赋值。当前无登录态，操作人默认写 system；
 * 接入鉴权后由当前用户提供器替换。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Component
public class AuditMetaObjectHandler implements MetaObjectHandler {

    private static final String DEFAULT_OPERATOR = "system";

    @Override
    public void insertFill(MetaObject metaObject) {
        strictInsertFill(metaObject, "tenantId", Long.class, 0L);
        strictInsertFill(metaObject, "creator", String.class, DEFAULT_OPERATOR);
        strictInsertFill(metaObject, "createTime", java.time.LocalDateTime.class, DateUtils.now());
        strictInsertFill(metaObject, "updater", String.class, DEFAULT_OPERATOR);
        strictInsertFill(metaObject, "updateTime", java.time.LocalDateTime.class, DateUtils.now());
        strictInsertFill(metaObject, "deleted", Integer.class, 0);
        strictInsertFill(metaObject, "rowVersion", Integer.class, 0);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        // 更新时必须强制覆盖：strictUpdateFill 仅在字段为空时填充，
        // 而更新实体通常带着库中原值，会导致 update_time 永远停在创建时间
        setFieldValByName("updater", DEFAULT_OPERATOR, metaObject);
        setFieldValByName("updateTime", DateUtils.now(), metaObject);
    }
}
