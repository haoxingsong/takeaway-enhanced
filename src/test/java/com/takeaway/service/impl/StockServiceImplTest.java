package com.takeaway.service.impl;

import com.takeaway.common.constant.RedisKeyConstant;
import com.takeaway.entity.Dish;
import com.takeaway.mapper.DishMapper;
import com.takeaway.service.StockService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存服务单元测试：验证 Lua 返回码解析与预热逻辑
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StockServiceImplTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private DishMapper dishMapper;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private StockServiceImpl stockService;

    @Test
    @DisplayName("预减成功：Lua 返回剩余库存")
    void tryDeductSuccess() {
        doReturn(48L).when(stringRedisTemplate)
                .execute(any(RedisScript.class), anyList(), anyString());

        long remain = stockService.tryDeduct(100L, 2);

        assertThat(remain).isEqualTo(48L);
    }

    @Test
    @DisplayName("库存不足：Lua 返回 -2")
    void tryDeductNotEnough() {
        doReturn(-2L).when(stringRedisTemplate)
                .execute(any(RedisScript.class), anyList(), anyString());

        long remain = stockService.tryDeduct(100L, 5);

        assertThat(remain).isEqualTo(StockService.NOT_ENOUGH);
    }

    @Test
    @DisplayName("未预热：执行结果为 null 视为库存未初始化")
    void tryDeductNotInitialized() {
        doReturn(null).when(stringRedisTemplate)
                .execute(any(RedisScript.class), anyList(), anyString());

        long remain = stockService.tryDeduct(100L, 1);

        assertThat(remain).isEqualTo(StockService.NOT_INITIALIZED);
    }

    @Test
    @DisplayName("全量预热：按菜品库存写入 Redis，空库存按 0 处理")
    void warmUpAll() {
        Dish dishA = new Dish();
        dishA.setId(1L);
        dishA.setStock(10);
        Dish dishB = new Dish();
        dishB.setId(2L);
        dishB.setStock(null);
        when(dishMapper.selectList(any())).thenReturn(List.of(dishA, dishB));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        int count = stockService.warmUpAll();

        assertThat(count).isEqualTo(2);
        verify(valueOperations).multiSetIfAbsent(Map.of(
                RedisKeyConstant.dishStockKey(1L), "10",
                RedisKeyConstant.dishStockKey(2L), "0"));
    }

    @Test
    @DisplayName("设置库存：空值按 0 写入")
    void setStockWithNull() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        stockService.setStock(9L, null);

        verify(valueOperations).set(eq(RedisKeyConstant.dishStockKey(9L)), eq("0"));
    }
}
