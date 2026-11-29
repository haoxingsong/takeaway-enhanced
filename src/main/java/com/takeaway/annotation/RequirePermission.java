package com.takeaway.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 数据权限注解
 * 声明式校验登录用户角色，支持逗号分隔的多角色，切面见 PermissionAspect
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequirePermission {

    /** 所需角色，多个用英文逗号分隔，如 "ADMIN,EMPLOYEE" */
    String value();
}
