package com.takeaway.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款记录出参
 */
@Data
public class RefundVO {

    /** 退款记录ID */
    private Long id;

    /** 订单ID */
    private Long orderId;

    /** 订单号 */
    private String orderNumber;

    /** 退款金额 */
    private BigDecimal amount;

    /** 退款原因 */
    private String reason;

    /** 状态：1申请中 2已退款 3已拒绝 */
    private Integer status;

    /** 审核备注 */
    private String auditRemark;

    /** 申请时间 */
    private LocalDateTime createTime;

    /** 审核时间 */
    private LocalDateTime auditTime;
}
