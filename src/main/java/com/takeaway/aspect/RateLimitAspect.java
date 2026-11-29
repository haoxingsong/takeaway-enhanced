package com.takeaway.aspect;

import com.takeaway.annotation.RateLimit;
import com.takeaway.common.constant.RedisKeyConstant;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.common.exception.BaseException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collections;

/**
 * 限流切面：Redis + Lua 固定窗口计数
 */
@Aspect
@Component
@Order(1)
@RequiredArgsConstructor
@Slf4j
public class RateLimitAspect {

    /** 触发限流的业务码 */
    private static final int TOO_MANY_REQUESTS = 429;

    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT = buildScript();

    private final StringRedisTemplate stringRedisTemplate;

    private static DefaultRedisScript<Long> buildScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/rate_limit.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        String name = StringUtils.hasText(rateLimit.key())
                ? rateLimit.key()
                : joinPoint.getSignature().getDeclaringType().getSimpleName()
                    + ":" + joinPoint.getSignature().getName();
        String key = RedisKeyConstant.rateLimitKey(name, resolveIdentity());

        Long allowed = stringRedisTemplate.execute(RATE_LIMIT_SCRIPT,
                Collections.singletonList(key),
                String.valueOf(rateLimit.limit()),
                String.valueOf(rateLimit.window()));
        if (allowed == null || allowed == 0L) {
            log.warn("触发接口限流，key={}，limit={}/{}s", key, rateLimit.limit(), rateLimit.window());
            throw new BaseException(TOO_MANY_REQUESTS, rateLimit.message());
        }
        return joinPoint.proceed();
    }

    /** 已登录用户按用户维度限流，未登录按 IP 维度 */
    private String resolveIdentity() {
        CurrentUser user = UserContext.get();
        if (user != null) {
            return "user:" + user.getId();
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            HttpServletRequest request = servletAttributes.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(forwarded)) {
                return "ip:" + forwarded.split(",")[0].trim();
            }
            return "ip:" + request.getRemoteAddr();
        }
        return "unknown";
    }
}
