package com.takeaway.common.constant;

/**
 * Redis Key 统一定义，避免散落在业务代码中
 */
public class RedisKeyConstant {

    private static final String PREFIX = "takeaway:";

    /** 菜品库存 key */
    public static String dishStockKey(Long dishId) {
        return PREFIX + "dish:stock:" + dishId;
    }

    /** 菜品库存分布式锁 key */
    public static String dishLockKey(Long dishId) {
        return PREFIX + "lock:dish:" + dishId;
    }

    private RedisKeyConstant() {
    }
}
