package com.takeaway.mq;

import com.takeaway.config.RabbitMQConfig;
import com.takeaway.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 订单超时取消消费者
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutConsumer {

    private final OrderService orderService;

    /**
     * 消费超时消息：订单已是支付/已取消等状态时直接忽略（幂等）
     */
    @RabbitListener(queues = RabbitMQConfig.ORDER_CANCEL_QUEUE)
    public void handleOrderTimeout(Long orderId) {
        log.info("收到订单超时消息，orderId={}", orderId);
        orderService.timeoutCancel(orderId);
    }
}
