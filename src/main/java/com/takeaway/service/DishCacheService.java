package com.takeaway.service;

import com.takeaway.vo.DishVO;

import java.util.List;

/**
 * 菜品列表缓存服务
 */
public interface DishCacheService {

    /** 查询分类下起售菜品（优先读缓存，未命中加锁回源） */
    List<DishVO> listByCategoryId(Long categoryId);

    /** 菜品发生变更时清除该分类的列表缓存 */
    void evict(Long categoryId);
}
