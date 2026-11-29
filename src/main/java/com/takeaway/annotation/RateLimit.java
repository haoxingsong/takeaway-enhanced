package com.takeaway.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口限流注解
 * 基于 Redis + Lua 固定窗口计数实现，切面见 RateLimitAspect
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /** 限流业务标识，为空时取「类名:方法名」 */
    String key() default "";

    /** 时间窗口内最大请求次数 */
    int limit() default 10;

    /** 时间窗口，单位秒 */
    int window() default 60;

    /** 触发限流时的提示信息 */
    String message() default "请求过于频繁，请稍后再试";
}
