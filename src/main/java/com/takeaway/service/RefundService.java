package com.takeaway.service;

import com.takeaway.dto.RefundApplyDTO;
import com.takeaway.vo.PageResult;
import com.takeaway.vo.RefundVO;

/**
 * 退款服务
 */
public interface RefundService {

    /** C 端：申请退款（订单需已支付且待接单） */
    void apply(RefundApplyDTO dto);

    /** 管理端：退款记录分页 */
    PageResult<RefundVO> pageQuery(Integer page, Integer pageSize, Integer status);

    /** 管理端：同意退款（取消订单、标记已退款、归还库存） */
    void agree(Long id, String remark);

    /** 管理端：拒绝退款（订单恢复为待接单） */
    void reject(Long id, String remark);
}
