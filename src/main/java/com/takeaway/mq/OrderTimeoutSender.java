package com.takeaway.mq;

import com.takeaway.config.RabbitMQConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 订单超时消息发送者
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutSender {

    private final RabbitTemplate rabbitTemplate;

    /**
     * 投递订单超时消息（消息在延迟队列中存活 order-timeout-minutes 后转为死信）
     */
    public void send(Long orderId) {
        rabbitTemplate.convertAndSend(RabbitMQConfig.ORDER_DELAY_EXCHANGE,
                RabbitMQConfig.ORDER_DELAY_ROUTING_KEY, orderId);
        log.info("已投递订单超时消息，orderId={}", orderId);
    }
}
