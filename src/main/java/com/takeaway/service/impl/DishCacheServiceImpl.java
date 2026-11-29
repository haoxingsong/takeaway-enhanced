package com.takeaway.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.takeaway.common.constant.RedisKeyConstant;
import com.takeaway.common.constant.StatusConstant;
import com.takeaway.dto.DishFlavorDTO;
import com.takeaway.entity.Dish;
import com.takeaway.entity.DishFlavor;
import com.takeaway.mapper.DishFlavorMapper;
import com.takeaway.mapper.DishMapper;
import com.takeaway.service.DishCacheService;
import com.takeaway.vo.DishVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 菜品列表缓存实现。
 * <p>
 * 三个保护点：
 * 1. 缓存击穿：未命中时用 Redisson 锁串行重建 + 双重检查；
 * 2. 缓存穿透：空结果写入短 TTL 的空列表；
 * 3. 缓存雪崩：正常数据 TTL 加随机抖动，打散过期时间。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DishCacheServiceImpl implements DishCacheService {

    /** 缓存基础过期时间（秒） */
    private static final long CACHE_TTL_SECONDS = 30 * 60L;

    /** TTL 随机抖动上限（秒） */
    private static final int CACHE_TTL_RANDOM_BOUND = 300;

    /** 空结果缓存时间（秒） */
    private static final long EMPTY_TTL_SECONDS = 60L;

    /** 重建缓存时等待锁的时间（秒） */
    private static final long LOCK_WAIT_SECONDS = 3L;

    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final DishMapper dishMapper;
    private final DishFlavorMapper dishFlavorMapper;
    private final ObjectMapper objectMapper;

    @Override
    public List<DishVO> listByCategoryId(Long categoryId) {
        String key = RedisKeyConstant.dishListKey(categoryId);
        List<DishVO> cached = readCache(key);
        if (cached != null) {
            return cached;
        }

        RLock lock = redissonClient.getLock(RedisKeyConstant.dishListLockKey(categoryId));
        try {
            if (!lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS)) {
                // 没抢到锁：其他线程大概率正在重建，稍后重读缓存，仍为空则直接回源
                List<DishVO> retry = readCache(key);
                return retry != null ? retry : queryFromDb(categoryId);
            }
            // 双重检查：拿到锁后确认缓存仍为空
            List<DishVO> doubleCheck = readCache(key);
            if (doubleCheck != null) {
                return doubleCheck;
            }
            List<DishVO> dishes = queryFromDb(categoryId);
            writeCache(key, dishes);
            return dishes;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return queryFromDb(categoryId);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    @Override
    public void evict(Long categoryId) {
        if (categoryId == null) {
            return;
        }
        stringRedisTemplate.delete(RedisKeyConstant.dishListKey(categoryId));
        log.info("清除菜品列表缓存，categoryId={}", categoryId);
    }

    /** 读取缓存；返回 null 表示未命中 */
    private List<DishVO> readCache(String key) {
        String json = stringRedisTemplate.opsForValue().get(key);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<DishVO>>() {
            });
        } catch (JsonProcessingException e) {
            // 缓存内容损坏，删除后回源
            log.warn("菜品列表缓存解析失败，key={}，已删除", key);
            stringRedisTemplate.delete(key);
            return null;
        }
    }

    private void writeCache(String key, List<DishVO> dishes) {
        try {
            String json = objectMapper.writeValueAsString(dishes);
            if (dishes.isEmpty()) {
                // 空列表用短 TTL，兼顾防穿透与数据及时性
                stringRedisTemplate.opsForValue().set(key, json, EMPTY_TTL_SECONDS, TimeUnit.SECONDS);
                return;
            }
            long ttl = CACHE_TTL_SECONDS + ThreadLocalRandom.current().nextInt(CACHE_TTL_RANDOM_BOUND);
            stringRedisTemplate.opsForValue().set(key, json, ttl, TimeUnit.SECONDS);
        } catch (JsonProcessingException e) {
            log.error("菜品列表缓存序列化失败，key={}", key, e);
        }
    }

    /** 回源：查询该分类下起售的菜品及口味 */
    private List<DishVO> queryFromDb(Long categoryId) {
        List<Dish> dishes = dishMapper.selectList(new LambdaQueryWrapper<Dish>()
                .eq(Dish::getCategoryId, categoryId)
                .eq(Dish::getStatus, StatusConstant.ENABLE)
                .orderByDesc(Dish::getUpdateTime));
        if (dishes.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> dishIds = dishes.stream().map(Dish::getId).collect(Collectors.toList());
        Map<Long, List<DishFlavor>> flavorMap = dishFlavorMapper.selectList(
                        new LambdaQueryWrapper<DishFlavor>().in(DishFlavor::getDishId, dishIds))
                .stream()
                .collect(Collectors.groupingBy(DishFlavor::getDishId));

        return dishes.stream()
                .map(dish -> {
                    DishVO vo = new DishVO();
                    BeanUtils.copyProperties(dish, vo);
                    List<DishFlavor> flavors = flavorMap.getOrDefault(dish.getId(), Collections.emptyList());
                    vo.setFlavors(flavors.stream()
                            .map(flavor -> {
                                DishFlavorDTO flavorDTO = new DishFlavorDTO();
                                BeanUtils.copyProperties(flavor, flavorDTO);
                                return flavorDTO;
                            })
                            .collect(Collectors.toList()));
                    return vo;
                })
                .collect(Collectors.toList());
    }
}
