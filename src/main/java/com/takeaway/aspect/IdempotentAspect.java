package com.takeaway.aspect;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.takeaway.annotation.Idempotent;
import com.takeaway.common.constant.RedisKeyConstant;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.common.exception.BaseException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * 幂等切面：Redis SETNX 占位，重复请求直接拒绝。
 * <p>
 * 业务执行失败时释放占位，允许调用方重试；执行成功则保留到过期时间。
 */
@Aspect
@Component
@Order(2)
@RequiredArgsConstructor
@Slf4j
public class IdempotentAspect {

    /** 重复提交的业务码 */
    private static final int CONFLICT = 409;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        String name = StringUtils.hasText(idempotent.key())
                ? idempotent.key()
                : joinPoint.getSignature().getDeclaringType().getSimpleName()
                    + ":" + joinPoint.getSignature().getName();
        String key = RedisKeyConstant.idempotentKey(name, resolveIdentity(), sign(joinPoint));

        Boolean acquired = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, "1", idempotent.expire(), TimeUnit.SECONDS);
        if (!Boolean.TRUE.equals(acquired)) {
            log.warn("拦截重复提交，key={}", key);
            throw new BaseException(CONFLICT, idempotent.message());
        }

        try {
            return joinPoint.proceed();
        } catch (Throwable e) {
            // 业务失败：释放幂等占位，允许调用方重试
            stringRedisTemplate.delete(key);
            throw e;
        }
    }

    /** 已登录用户按用户维度幂等 */
    private String resolveIdentity() {
        CurrentUser user = UserContext.get();
        return user != null ? "user:" + user.getId() : "anonymous";
    }

    /** 用入参摘要作为幂等键的一部分，区分不同请求内容 */
    private String sign(ProceedingJoinPoint joinPoint) {
        try {
            String payload = objectMapper.writeValueAsString(Arrays.asList(joinPoint.getArgs()));
            return DigestUtils.md5DigestAsHex(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // 入参无法序列化时退化为参数哈希，保证仍有区分度
            return Integer.toHexString(Arrays.deepHashCode(joinPoint.getArgs()));
        }
    }
}
