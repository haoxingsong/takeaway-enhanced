package com.takeaway.service.impl;

import com.takeaway.common.constant.OrderConstant;
import com.takeaway.common.context.CurrentUser;
import com.takeaway.common.context.UserContext;
import com.takeaway.common.exception.BaseException;
import com.takeaway.dto.OrdersCancelDTO;
import com.takeaway.dto.OrdersSubmitDTO;
import com.takeaway.entity.AddressBook;
import com.takeaway.entity.Dish;
import com.takeaway.entity.OrderDetail;
import com.takeaway.entity.Orders;
import com.takeaway.entity.ShoppingCart;
import com.takeaway.mapper.AddressBookMapper;
import com.takeaway.mapper.DishMapper;
import com.takeaway.mapper.OrderDetailMapper;
import com.takeaway.mapper.OrdersMapper;
import com.takeaway.mapper.ShoppingCartMapper;
import com.takeaway.mq.OrderTimeoutSender;
import com.takeaway.service.StockService;
import com.takeaway.vo.OrderSubmitVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 下单核心逻辑单元测试：库存扣减、订单生成、失败补偿、取消归还库存
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderServiceImplTest {

    private static final Long USER_ID = 1L;

    @Mock
    private OrdersMapper ordersMapper;

    @Mock
    private OrderDetailMapper orderDetailMapper;

    @Mock
    private ShoppingCartMapper shoppingCartMapper;

    @Mock
    private DishMapper dishMapper;

    @Mock
    private AddressBookMapper addressBookMapper;

    @Mock
    private StockService stockService;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private OrderTimeoutSender orderTimeoutSender;

    @InjectMocks
    private OrderServiceImpl orderService;

    private RLock lock;

    /**
     * 纯 Mockito 测试没有 MyBatis-Plus 的启动过程，需手动初始化 Lambda 列缓存，
     * 否则 LambdaUpdateWrapper 解析字段名时会抛「can not find lambda cache」。
     */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Dish.class);
        TableInfoHelper.initTableInfo(assistant, Orders.class);
        TableInfoHelper.initTableInfo(assistant, OrderDetail.class);
        TableInfoHelper.initTableInfo(assistant, ShoppingCart.class);
    }

    @BeforeEach
    void setUp() throws InterruptedException {
        CurrentUser user = new CurrentUser();
        user.setId(USER_ID);
        user.setUsername("tester");
        user.setRole("USER");
        UserContext.set(user);

        lock = mock(RLock.class);
        when(redissonClient.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        UserContext.remove();
    }

    @Test
    @DisplayName("下单成功：扣减库存、生成订单与明细、清空购物车、投递超时消息")
    void submitSuccess() {
        mockAddress(USER_ID);
        mockCart();
        mockDish(50);
        when(stockService.tryDeduct(100L, 2)).thenReturn(48L);
        when(dishMapper.update(isNull(), any())).thenReturn(1);
        when(ordersMapper.insert(any(Orders.class))).thenAnswer(invocation -> {
            Orders orders = invocation.getArgument(0);
            orders.setId(999L);
            return 1;
        });

        OrderSubmitVO vo = orderService.submit(submitDTO());

        assertThat(vo.getId()).isEqualTo(999L);
        assertThat(vo.getOrderAmount()).isEqualByComparingTo("56.00");
        verify(stockService).tryDeduct(100L, 2);
        verify(orderDetailMapper).insert(argThat((OrderDetail detail) ->
                detail.getDishId().equals(100L) && detail.getNumber() == 2));
        verify(shoppingCartMapper).delete(any());
        verify(orderTimeoutSender).send(999L);
        verify(lock).unlock();
    }

    @Test
    @DisplayName("库存不足：直接拒绝下单，不落订单")
    void submitStockNotEnough() {
        mockAddress(USER_ID);
        mockCart();
        mockDish(50);
        when(stockService.tryDeduct(100L, 2)).thenReturn(StockService.NOT_ENOUGH);

        assertThatThrownBy(() -> orderService.submit(submitDTO()))
                .isInstanceOf(BaseException.class)
                .hasMessageContaining("库存不足");

        verify(ordersMapper, never()).insert(any(Orders.class));
        verify(lock).unlock();
    }

    @Test
    @DisplayName("库存未预热：提示先执行预热")
    void submitStockNotInitialized() {
        mockAddress(USER_ID);
        mockCart();
        mockDish(50);
        when(stockService.tryDeduct(100L, 2)).thenReturn(StockService.NOT_INITIALIZED);

        assertThatThrownBy(() -> orderService.submit(submitDTO()))
                .isInstanceOf(BaseException.class)
                .hasMessageContaining("库存未初始化");
    }

    @Test
    @DisplayName("DB 条件扣减影响 0 行：回滚 Redis 预减库存")
    void submitDbDeductFailedThenRollback() {
        mockAddress(USER_ID);
        mockCart();
        mockDish(50);
        when(stockService.tryDeduct(100L, 2)).thenReturn(48L);
        when(dishMapper.update(isNull(), any())).thenReturn(0);

        assertThatThrownBy(() -> orderService.submit(submitDTO()))
                .isInstanceOf(BaseException.class)
                .hasMessageContaining("库存不足");

        verify(stockService).rollback(100L, 2);
        verify(ordersMapper, never()).insert(any(Orders.class));
    }

    @Test
    @DisplayName("收货地址不属于当前用户：拒绝下单")
    void submitAddressNotOwned() {
        mockAddress(2L);

        assertThatThrownBy(() -> orderService.submit(submitDTO()))
                .isInstanceOf(BaseException.class)
                .hasMessageContaining("收货地址无效");

        verifyNoInteractions(stockService);
    }

    @Test
    @DisplayName("购物车为空：拒绝下单")
    void submitEmptyCart() {
        mockAddress(USER_ID);
        when(shoppingCartMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> orderService.submit(submitDTO()))
                .isInstanceOf(BaseException.class)
                .hasMessageContaining("购物车为空");

        verifyNoInteractions(stockService);
    }

    @Test
    @DisplayName("取消已支付订单：标记已退款并归还库存")
    void cancelRestoreStock() {
        Orders orders = new Orders();
        orders.setId(500L);
        orders.setUserId(USER_ID);
        orders.setStatus(OrderConstant.TO_BE_CONFIRMED);
        orders.setPayStatus(OrderConstant.PAID);
        when(ordersMapper.selectById(500L)).thenReturn(orders);

        OrderDetail detail = new OrderDetail();
        detail.setOrderId(500L);
        detail.setDishId(100L);
        detail.setNumber(2);
        when(orderDetailMapper.selectList(any())).thenReturn(List.of(detail));
        when(stockService.getStock(100L)).thenReturn(48);
        when(dishMapper.update(isNull(), any())).thenReturn(1);

        OrdersCancelDTO dto = new OrdersCancelDTO();
        dto.setId(500L);
        dto.setCancelReason("不想吃了");
        orderService.cancel(dto);

        verify(ordersMapper).updateById(argThat((Orders update) ->
                OrderConstant.CANCELLED.equals(update.getStatus())
                        && OrderConstant.REFUNDED.equals(update.getPayStatus())));
        verify(stockService).rollback(100L, 2);
        verify(dishMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("超时消息消费：订单已支付时直接忽略，保证幂等")
    void timeoutCancelIgnorePaidOrder() {
        Orders orders = new Orders();
        orders.setId(600L);
        orders.setUserId(USER_ID);
        orders.setStatus(OrderConstant.CONFIRMED);
        when(ordersMapper.selectById(600L)).thenReturn(orders);

        orderService.timeoutCancel(600L);

        verify(ordersMapper, never()).updateById(any(Orders.class));
        verifyNoInteractions(stockService);
    }

    private OrdersSubmitDTO submitDTO() {
        OrdersSubmitDTO dto = new OrdersSubmitDTO();
        dto.setAddressBookId(10L);
        dto.setPayMethod(1);
        dto.setRemark("少辣");
        return dto;
    }

    private void mockAddress(Long ownerId) {
        AddressBook addressBook = new AddressBook();
        addressBook.setId(10L);
        addressBook.setUserId(ownerId);
        addressBook.setConsignee("张三");
        addressBook.setPhone("13800000000");
        addressBook.setProvince("北京市");
        addressBook.setCity("海淀区");
        addressBook.setDistrict("中关村");
        addressBook.setDetail("1 号楼");
        when(addressBookMapper.selectById(10L)).thenReturn(addressBook);
    }

    private void mockCart() {
        ShoppingCart cart = new ShoppingCart();
        cart.setId(1L);
        cart.setUserId(USER_ID);
        cart.setDishId(100L);
        cart.setDishFlavor("");
        cart.setNumber(2);
        cart.setAmount(new BigDecimal("56.00"));
        when(shoppingCartMapper.selectList(any())).thenReturn(List.of(cart));
    }

    private void mockDish(Integer stock) {
        Dish dish = new Dish();
        dish.setId(100L);
        dish.setName("宫保鸡丁");
        dish.setImage("/upload/dish.png");
        dish.setPrice(new BigDecimal("28.00"));
        dish.setStock(stock);
        dish.setStatus(1);
        when(dishMapper.selectBatchIds(anyCollection())).thenReturn(List.of(dish));
    }
}
