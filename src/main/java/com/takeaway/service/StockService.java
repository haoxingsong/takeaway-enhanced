package com.takeaway.service;

/**
 * 菜品库存服务（Redis 预减库存）
 */
public interface StockService {

    /** Lua 返回码：库存 key 不存在（未预热） */
    long NOT_INITIALIZED = -1L;

    /** Lua 返回码：库存不足 */
    long NOT_ENOUGH = -2L;

    /**
     * 全量预热：把 DB 库存同步到 Redis（仅填充缺失 key，不覆盖运行中数据）
     *
     * @return 处理的菜品数量
     */
    int warmUpAll();

    /** 覆盖单个菜品库存（新增/编辑菜品时同步） */
    void setStock(Long dishId, Integer stock);

    /**
     * 原子预减库存
     *
     * @return >=0 扣减成功并返回剩余库存；{@link #NOT_INITIALIZED} 未预热；{@link #NOT_ENOUGH} 库存不足
     */
    long tryDeduct(Long dishId, Integer number);

    /** 回滚预减（下单失败时补偿） */
    void rollback(Long dishId, Integer number);

    /** 查询 Redis 中的库存，未预热返回 null */
    Integer getStock(Long dishId);

    /** 删除菜品时清理库存 key */
    void remove(Long dishId);
}
