package com.takeaway.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口幂等注解
 * 基于 Redis SETNX 防止重复提交，切面见 IdempotentAspect
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /** 幂等业务标识，为空时取「类名:方法名」 */
    String key() default "";

    /** 幂等键过期时间，单位秒 */
    int expire() default 3;

    /** 重复提交时的提示信息 */
    String message() default "请勿重复提交";
}
