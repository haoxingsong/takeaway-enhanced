package com.takeaway.aspect;

import com.takeaway.annotation.RequirePermission;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.common.exception.BaseException;
import com.takeaway.common.result.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 数据权限切面：按登录用户的角色做访问隔离。
 * <p>
 * 单店模型下不存在门店维度，数据边界统一由 UserContext 在 Service 层限定；
 * 角色维度在此通过注解声明式校验（如员工管理仅管理员可操作）。
 */
@Aspect
@Component
@Order(0)
@Slf4j
public class PermissionAspect {

    @Around("@annotation(requirePermission) || @within(requirePermission)")
    public Object around(ProceedingJoinPoint joinPoint, RequirePermission requirePermission) throws Throwable {
        CurrentUser user = UserContext.get();
        if (user == null) {
            throw new BaseException(ResultCode.UNAUTHORIZED);
        }
        if (!matches(user.getRole(), requirePermission.value())) {
            log.warn("权限校验未通过，username={} role={} 需要={}",
                    user.getUsername(), user.getRole(), requirePermission.value());
            throw new BaseException(ResultCode.FORBIDDEN);
        }
        return joinPoint.proceed();
    }

    /** 支持逗号分隔的多角色，如 "ADMIN,EMPLOYEE" */
    private boolean matches(String role, String required) {
        if (role == null) {
            return false;
        }
        for (String item : required.split(",")) {
            if (item.trim().equalsIgnoreCase(role)) {
                return true;
            }
        }
        return false;
    }
}
