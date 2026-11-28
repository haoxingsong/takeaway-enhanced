package com.takeaway.service.impl;

import com.takeaway.common.constant.RedisKeyConstant;
import com.takeaway.entity.Dish;
import com.takeaway.mapper.DishMapper;
import com.takeaway.service.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 菜品库存服务实现：基于 Redis + Lua 保证扣减原子性
 */
@Service
@RequiredArgsConstructor
public class StockServiceImpl implements StockService {

    /** 库存预减脚本（类加载时编译一次，复用） */
    private static final DefaultRedisScript<Long> DEDUCT_SCRIPT = buildDeductScript();

    private final StringRedisTemplate stringRedisTemplate;
    private final DishMapper dishMapper;

    private static DefaultRedisScript<Long> buildDeductScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/deduct_stock.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Override
    public int warmUpAll() {
        List<Dish> dishes = dishMapper.selectList(null);
        if (dishes.isEmpty()) {
            return 0;
        }
        Map<String, String> stockMap = new HashMap<>(dishes.size());
        for (Dish dish : dishes) {
            stockMap.put(RedisKeyConstant.dishStockKey(dish.getId()),
                    String.valueOf(dish.getStock() == null ? 0 : dish.getStock()));
        }
        // 只填充缺失 key，避免把运行中已扣减的库存重置回初始值
        stringRedisTemplate.opsForValue().multiSetIfAbsent(stockMap);
        return stockMap.size();
    }

    @Override
    public void setStock(Long dishId, Integer stock) {
        stringRedisTemplate.opsForValue().set(RedisKeyConstant.dishStockKey(dishId),
                String.valueOf(stock == null ? 0 : stock));
    }

    @Override
    public long tryDeduct(Long dishId, Integer number) {
        Long result = stringRedisTemplate.execute(DEDUCT_SCRIPT,
                Collections.singletonList(RedisKeyConstant.dishStockKey(dishId)),
                String.valueOf(number));
        return result == null ? NOT_INITIALIZED : result;
    }

    @Override
    public void rollback(Long dishId, Integer number) {
        stringRedisTemplate.opsForValue().increment(RedisKeyConstant.dishStockKey(dishId), number);
    }

    @Override
    public Integer getStock(Long dishId) {
        String value = stringRedisTemplate.opsForValue().get(RedisKeyConstant.dishStockKey(dishId));
        return value == null ? null : Integer.valueOf(value);
    }

    @Override
    public void remove(Long dishId) {
        stringRedisTemplate.delete(RedisKeyConstant.dishStockKey(dishId));
    }
}
