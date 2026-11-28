package com.takeaway.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 订单超时取消的 RabbitMQ 配置：TTL + 死信交换机（DLX）实现延迟队列。
 * <p>
 * 流程：下单 → 投递到延迟队列（无消费者，消息 TTL 到期后成为死信）
 * → 死信路由到取消交换机 → 取消队列被消费 → 检查订单状态并取消。
 */
@Configuration
public class RabbitMQConfig {

    /** 延迟队列（仅存放消息，等 TTL 到期） */
    public static final String ORDER_DELAY_QUEUE = "takeaway.order.delay.queue";
    public static final String ORDER_DELAY_EXCHANGE = "takeaway.order.delay.exchange";
    public static final String ORDER_DELAY_ROUTING_KEY = "order.delay";

    /** 取消队列（真正被消费） */
    public static final String ORDER_CANCEL_QUEUE = "takeaway.order.cancel.queue";
    public static final String ORDER_CANCEL_EXCHANGE = "takeaway.order.cancel.exchange";
    public static final String ORDER_CANCEL_ROUTING_KEY = "order.cancel";

    /** 订单超时时间，单位分钟 */
    @Value("${takeaway.order-timeout-minutes:15}")
    private int orderTimeoutMinutes;

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public DirectExchange orderDelayExchange() {
        return new DirectExchange(ORDER_DELAY_EXCHANGE, true, false);
    }

    @Bean
    public Queue orderDelayQueue() {
        return QueueBuilder.durable(ORDER_DELAY_QUEUE)
                // 消息级 TTL：到期后转为死信
                .withArgument("x-message-ttl", orderTimeoutMinutes * 60 * 1000L)
                .withArgument("x-dead-letter-exchange", ORDER_CANCEL_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", ORDER_CANCEL_ROUTING_KEY)
                .build();
    }

    @Bean
    public DirectExchange orderCancelExchange() {
        return new DirectExchange(ORDER_CANCEL_EXCHANGE, true, false);
    }

    @Bean
    public Queue orderCancelQueue() {
        return QueueBuilder.durable(ORDER_CANCEL_QUEUE).build();
    }

    @Bean
    public Binding orderDelayBinding() {
        return BindingBuilder.bind(orderDelayQueue())
                .to(orderDelayExchange())
                .with(ORDER_DELAY_ROUTING_KEY);
    }

    @Bean
    public Binding orderCancelBinding() {
        return BindingBuilder.bind(orderCancelQueue())
                .to(orderCancelExchange())
                .with(ORDER_CANCEL_ROUTING_KEY);
    }
}
