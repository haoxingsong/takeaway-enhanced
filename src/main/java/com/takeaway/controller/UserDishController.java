package com.takeaway.controller;

import com.takeaway.annotation.RateLimit;
import com.takeaway.common.result.Result;
import com.takeaway.service.DishCacheService;
import com.takeaway.vo.DishVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 菜品浏览（C 端）
 */
@RestController
@RequestMapping("/api/user/dish")
@RequiredArgsConstructor
public class UserDishController {

    private final DishCacheService dishCacheService;

    /** 按分类查询起售菜品（带缓存，热点接口限流） */
    @RateLimit(key = "dish:list", limit = 20, window = 1)
    @GetMapping("/list")
    public Result<List<DishVO>> list(@RequestParam Long categoryId) {
        return Result.success(dishCacheService.listByCategoryId(categoryId));
    }
}
