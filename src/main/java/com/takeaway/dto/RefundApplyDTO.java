package com.takeaway.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 退款申请入参
 */
@Data
public class RefundApplyDTO {

    /** 订单ID */
    @NotNull(message = "订单ID不能为空")
    private Long orderId;

    /** 退款原因 */
    private String reason;
}
